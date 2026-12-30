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
package org.eclipse.persistence.jpa.test.query;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.annotations.AdditionalCriteria;
import org.eclipse.persistence.annotations.Multitenant;
import org.eclipse.persistence.annotations.TenantDiscriminatorColumn;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

/**
 * DELETE statements with a condition on a table that they also delete from, such as a collection table.
 * The rows of that table are deleted first, which must not change the result of the condition.
 * <p>
 * Persons 1 to 6: 1, 2 and 3 have tags, 2 and 4 have phones, 3 and 4 have visited a city.
 * 1, 3 and 5 are students, their grade is the id. 1 has a course.
 */
@RunWith(EmfRunner.class)
public class TestDeleteByCollection {

    /** More composite keys than fit in one DELETE statement. */
    private static final int ORDERS = 600;

    @Entity(name = "DeletePerson")
    @Table(name = "DELETE_PERSON")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class DeletePerson {
        @Id
        int id;
        @ElementCollection
        @CollectionTable(name = "DELETE_TAG")
        Set<String> tags = new HashSet<>();
        @ElementCollection
        @CollectionTable(name = "DELETE_PHONE")
        Set<String> phones = new HashSet<>();
        @ManyToMany
        @JoinTable(name = "DELETE_VISIT")
        List<DeleteCity> visited = new ArrayList<>();
        @ManyToMany
        @JoinTable(name = "DELETE_FOLLOWER", joinColumns = @JoinColumn(name = "FOLLOWER_ID"), inverseJoinColumns = @JoinColumn(name = "FOLLOWED_ID"))
        List<DeletePerson> followed = new ArrayList<>();
        /** The same table as the other relationship, it isn't the inverse side. */
        @ManyToMany
        @JoinTable(name = "DELETE_FOLLOWER", joinColumns = @JoinColumn(name = "FOLLOWED_ID"), inverseJoinColumns = @JoinColumn(name = "FOLLOWER_ID"))
        List<DeletePerson> followers = new ArrayList<>();
    }

    @Entity(name = "DeleteStudent")
    @Table(name = "DELETE_STUDENT")
    public static class DeleteStudent extends DeletePerson {
        int grade;
        @ElementCollection
        @CollectionTable(name = "DELETE_COURSE")
        Set<String> courses = new HashSet<>();
    }

    @Entity(name = "DeleteCity")
    @Table(name = "DELETE_CITY")
    public static class DeleteCity {
        @Id
        int id;
    }

    @Embeddable
    public static class DeleteOrderId {
        @Column(name = "ORDER_NUMBER")
        int number;
        @Column(name = "ORDER_SHOP")
        String shop;

        public DeleteOrderId() {
        }

        DeleteOrderId(int number, String shop) {
            this.number = number;
            this.shop = shop;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof DeleteOrderId id && id.number == number && id.shop.equals(shop);
        }

        @Override
        public int hashCode() {
            return Objects.hash(number, shop);
        }
    }

    @Entity(name = "DeleteOrder")
    @Table(name = "DELETE_ORDER")
    public static class DeleteOrder {
        @EmbeddedId
        DeleteOrderId id;
        @ElementCollection
        @CollectionTable(name = "DELETE_ITEM")
        Set<String> items = new HashSet<>();
    }

    @Entity(name = "DeleteProduct")
    @Table(name = "DELETE_PRODUCT")
    public static class DeleteProduct {
        @Id
        int id;
        /** It can be null, some databases don't allow that for a column with a unique or foreign key. */
        @Column(name = "PRODUCT_CODE")
        String code;
        DeleteProductInfo info = new DeleteProductInfo();
        @ElementCollection
        @CollectionTable(name = "DELETE_LABEL", joinColumns = @JoinColumn(name = "LABEL_CODE", referencedColumnName = "PRODUCT_CODE"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Set<String> labels = new HashSet<>();
    }

    @Embeddable
    public static class DeleteProductInfo {
        int weight;
        @ManyToOne(fetch = FetchType.LAZY)
        DeleteProduct successor;
    }

    /** The code is shorter than the column, the database adds blanks. */
    @Entity(name = "DeleteCountry")
    @Table(name = "DELETE_COUNTRY")
    public static class DeleteCountry {
        @Id
        @Column(name = "COUNTRY_CODE", columnDefinition = "CHAR(5) NOT NULL")
        String code;
        @ElementCollection
        @CollectionTable(name = "DELETE_LANGUAGE")
        Set<String> languages = new HashSet<>();
    }

    /** The key is read as byte[] on some databases. */
    @Entity(name = "DeleteDocument")
    @Table(name = "DELETE_DOCUMENT")
    public static class DeleteDocument {
        @Id
        @Column(name = "DOCUMENT_ID")
        UUID id;
        @ElementCollection
        @CollectionTable(name = "DELETE_PAGE")
        Set<String> pages = new HashSet<>();
    }

    @Entity(name = "DeletePlace")
    @Table(name = "DELETE_PLACE")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class DeletePlace {
        @Id
        int id;
    }

    @Entity(name = "DeleteBuilding")
    @Table(name = "DELETE_BUILDING")
    @SecondaryTable(name = "DELETE_ADDRESS")
    public static class DeleteBuilding extends DeletePlace {
        int floors;
        @Column(table = "DELETE_ADDRESS")
        String street;
    }

    @Entity(name = "DeleteSchool")
    @Table(name = "DELETE_SCHOOL")
    public static class DeleteSchool extends DeleteBuilding {
        int classes;
        @Column(name = "SCHOOL_CODE")
        String code;
        /** It refers to a column of the table of this class. */
        @ElementCollection
        @CollectionTable(name = "DELETE_LESSON", joinColumns = @JoinColumn(name = "LESSON_CODE", referencedColumnName = "SCHOOL_CODE"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Set<String> lessons = new HashSet<>();
    }

    /** The same table as another subclass. */
    @Entity(name = "DeleteCollege")
    @Table(name = "DELETE_SCHOOL")
    public static class DeleteCollege extends DeletePlace {
        @Column(name = "SCHOOL_CODE")
        String code;
        @ElementCollection
        @CollectionTable(name = "DELETE_LECTURE", joinColumns = @JoinColumn(name = "LECTURE_CODE", referencedColumnName = "SCHOOL_CODE"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Set<String> lectures = new HashSet<>();
    }

    @Entity(name = "DeleteVehicle")
    @Table(name = "DELETE_VEHICLE")
    public static class DeleteVehicle {
        @Id
        int id;
    }

    @Entity(name = "DeleteMotorVehicle")
    public static class DeleteMotorVehicle extends DeleteVehicle {
        int maxSpeed;
    }

    @Entity(name = "DeleteCar")
    @SecondaryTable(name = "DELETE_ENGINE")
    public static class DeleteCar extends DeleteMotorVehicle {
        @Column(table = "DELETE_ENGINE")
        int cylinders;
    }

    /** The same secondary table as the other subclass. */
    @Entity(name = "DeleteTruck")
    @SecondaryTable(name = "DELETE_ENGINE")
    public static class DeleteTruck extends DeleteMotorVehicle {
        @Column(table = "DELETE_ENGINE")
        int gears;
        @ManyToOne(fetch = FetchType.LAZY)
        DeleteVehicle trailer;
        @ElementCollection
        @CollectionTable(name = "DELETE_LOAD")
        Set<String> loads = new HashSet<>();
    }

    @Entity(name = "DeleteAnimal")
    @Table(name = "DELETE_ANIMAL")
    public static class DeleteAnimal {
        @Id
        int id;
        String name;
        /** Unique only within a class. */
        @Column(name = "ANIMAL_TAG")
        String tag;
        @ElementCollection
        @CollectionTable(name = "DELETE_FOOD")
        Set<String> foods = new HashSet<>();
    }

    @Entity(name = "DeleteMammal")
    public static class DeleteMammal extends DeleteAnimal {
        int legs;
    }

    /** A subclass in the same table as the other classes, only its collections have tables of their own. */
    @Entity(name = "DeleteDog")
    public static class DeleteDog extends DeleteMammal {
        @ElementCollection
        @CollectionTable(name = "DELETE_TRICK", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Set<String> tricks = new HashSet<>();
        @ManyToMany
        @JoinTable(name = "DELETE_FRIEND")
        List<DeleteCity> friends = new ArrayList<>();
        @Column(name = "DOG_CODE")
        String code;
        /** It refers to a column that only this class has. */
        @ElementCollection
        @CollectionTable(name = "DELETE_COMMAND", joinColumns = @JoinColumn(name = "COMMAND_CODE", referencedColumnName = "DOG_CODE"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Set<String> commands = new HashSet<>();
        /** It refers to a column that all classes have. */
        @ElementCollection
        @CollectionTable(name = "DELETE_TOY", joinColumns = @JoinColumn(name = "TOY_TAG", referencedColumnName = "ANIMAL_TAG"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Set<String> toys = new HashSet<>();
    }

    @Entity(name = "DeleteTerrier")
    public static class DeleteTerrier extends DeleteDog {
    }

    @Entity(name = "DeleteFiltered")
    @Table(name = "DELETE_FILTERED")
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    @AdditionalCriteria("this.archived = false")
    public static class DeleteFiltered {
        @Id
        int id;
        boolean archived;
        String code;
        @ElementCollection
        @CollectionTable(name = "DELETE_FILTERED_MARK")
        Set<String> marks = new HashSet<>();
    }

    @Entity(name = "DeleteFilteredDog")
    public static class DeleteFilteredDog extends DeleteFiltered {
        @ElementCollection
        @CollectionTable(name = "DELETE_FILTERED_TRICK")
        Set<String> tricks = new HashSet<>();
        /** The same, but it refers to a column other than the key. */
        @ElementCollection
        @CollectionTable(name = "DELETE_FILTERED_TOY", joinColumns = @JoinColumn(name = "CODE", referencedColumnName = "CODE"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Set<String> toys = new HashSet<>();
    }

    /** Its additional criteria must not filter what a delete of the parent class removes. */
    @Entity(name = "DeleteFilteredPuppy")
    @AdditionalCriteria("this.archived = :puppyArchived")
    public static class DeleteFilteredPuppy extends DeleteFilteredDog {
    }

    /** Its collection has the same table as the one of the dogs. */
    @Entity(name = "DeleteActor")
    public static class DeleteActor {
        @Id
        int id;
        @ElementCollection
        @CollectionTable(name = "DELETE_TRICK", joinColumns = @JoinColumn(name = "DeleteDog_ID"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        @Column(name = "TRICKS")
        Set<String> tricks = new HashSet<>();
    }

    /** Another tenant may have a note with the same id. */
    @Entity(name = "DeleteNote")
    @Table(name = "DELETE_NOTE")
    @Multitenant
    @TenantDiscriminatorColumn(name = "NOTE_TENANT")
    public static class DeleteNote {
        @Id
        @Column(name = "NOTE_ID")
        int id;
        @ElementCollection
        @CollectionTable(name = "DELETE_LINE")
        @Column(name = "LINE_TEXT")
        Set<String> lines = new HashSet<>();
    }

    @Emf(name = "deleteByCollection", createTables = DDLGen.DROP_CREATE, classes = {DeletePerson.class, DeleteStudent.class,
            DeleteCity.class, DeleteOrderId.class, DeleteOrder.class, DeleteProduct.class,
            DeleteProductInfo.class, DeleteCountry.class, DeletePlace.class, DeleteBuilding.class, DeleteSchool.class, DeleteCollege.class,
            DeleteVehicle.class, DeleteMotorVehicle.class, DeleteCar.class, DeleteTruck.class,
            DeleteAnimal.class, DeleteMammal.class, DeleteDog.class, DeleteTerrier.class, DeleteActor.class,
            DeleteFiltered.class, DeleteFilteredDog.class, DeleteFilteredPuppy.class})
    private EntityManagerFactory emf;

    /** Its tables can't be created on HSQLDB. */
    @Emf(name = "deleteByCollectionDocument", createTables = DDLGen.DROP_CREATE, classes = DeleteDocument.class)
    private EntityManagerFactory documentEmf;

    @Emf(name = "deleteByCollectionTenant", createTables = DDLGen.DROP_CREATE, classes = DeleteNote.class,
            properties = @Property(name = "eclipselink.tenant-id", value = "tenant"))
    private EntityManagerFactory tenantEmf;

    @Before
    public void setUp() {
        emf.runInTransaction(em -> {
            DeleteCity city = new DeleteCity();
            city.id = 1;
            em.persist(city);
            for (int i = 1; i <= 6; i++) {
                DeletePerson person;
                if (i % 2 == 1) {
                    DeleteStudent student = new DeleteStudent();
                    student.grade = i;
                    if (i == 1) {
                        student.courses.add("course");
                    }
                    person = student;
                } else {
                    person = new DeletePerson();
                }
                person.id = i;
                if (i <= 3) {
                    person.tags.add("a");
                    person.tags.add("b" + i);
                }
                if (i == 2 || i == 4) {
                    person.phones.add("phone" + i);
                }
                if (i == 3 || i == 4) {
                    person.visited.add(city);
                }
                em.persist(person);
            }
        });
    }

    @After
    public void tearDown() {
        emf.runInTransaction(em -> {
            for (String table : List.of("FOOD", "TRICK", "FRIEND", "COMMAND", "TOY", "ANIMAL", "TAG", "PHONE", "VISIT", "FOLLOWER", "COURSE", "STUDENT", "PERSON", "CITY", "ITEM", "ORDER",
                    "LABEL", "PRODUCT", "LESSON", "LECTURE", "SCHOOL", "ADDRESS", "BUILDING", "PLACE", "LOAD", "ENGINE", "VEHICLE",
                    "LANGUAGE", "COUNTRY")) {
                em.createNativeQuery("DELETE FROM DELETE_" + table).executeUpdate();
            }
        });
        emf.getCache().evictAll();
    }

    @Test
    public void testIsNotEmpty() {
        assertDelete("DELETE FROM DeletePerson p WHERE p.tags IS NOT EMPTY", List.of(4, 5, 6), 0, 1, 1, 0);
    }

    @Test
    public void testIsEmpty() {
        assertDelete("DELETE FROM DeletePerson p WHERE p.tags IS EMPTY", List.of(1, 2, 3), 6, 1, 1, 1);
    }

    @Test
    public void testSize() {
        assertDelete("DELETE FROM DeletePerson p WHERE SIZE(p.phones) > 0", List.of(1, 3, 5, 6), 4, 0, 1, 1);
    }

    @Test
    public void testMemberOf() {
        assertDelete("DELETE FROM DeletePerson p WHERE 'b2' MEMBER OF p.tags", List.of(1, 3, 4, 5, 6), 4, 1, 2, 1);
    }

    @Test
    public void testSubquery() {
        assertDelete("DELETE FROM DeletePerson p WHERE EXISTS (SELECT q.id FROM DeletePerson q JOIN q.tags t WHERE q = p AND t = 'b3')",
                List.of(1, 2, 4, 5, 6), 4, 2, 1, 1);
    }

    @Test
    public void testManyToMany() {
        assertDelete("DELETE FROM DeletePerson p WHERE p.visited IS NOT EMPTY", List.of(1, 2, 5, 6), 4, 1, 0, 1);
    }

    @Test
    public void testTwoCollections() {
        assertDelete("DELETE FROM DeletePerson p WHERE p.tags IS NOT EMPTY AND p.phones IS EMPTY", List.of(2, 4, 5, 6), 2, 2, 1, 0);
    }

    /** The rows of the subclass table are deleted before those of the superclass table. */
    @Test
    public void testSubclassTable() {
        assertDelete("DELETE FROM DeletePerson p WHERE EXISTS (SELECT s.id FROM DeleteStudent s WHERE s.id = p.id AND s.grade > 2)",
                List.of(1, 2, 4, 6), 4, 2, 1, 1);
    }

    @Test
    public void testSubclass() {
        assertDelete("DELETE FROM DeleteStudent s WHERE s.courses IS NOT EMPTY", List.of(2, 3, 4, 5, 6), 4, 2, 2, 0);
        assertDelete("DELETE FROM DeleteStudent s WHERE s.tags IS NOT EMPTY", List.of(2, 4, 5, 6), 2, 2, 1, 0);
    }

    @Test
    public void testNoMatch() {
        assertDelete("DELETE FROM DeletePerson p WHERE 'c' MEMBER OF p.tags", List.of(1, 2, 3, 4, 5, 6), 6, 2, 2, 1);
    }

    /** The prepared query is used again with other parameters. */
    @Test
    public void testParameters() {
        String jpql = "DELETE FROM DeletePerson p WHERE :tag MEMBER OF p.tags AND p.id < :id";
        assertDelete(em -> em.createQuery(jpql).setParameter("tag", "a").setParameter("id", 3).executeUpdate(), List.of(3, 4, 5, 6), 2, 1, 2, 0);
        assertDelete(em -> em.createQuery(jpql).setParameter("tag", "b3").setParameter("id", 9).executeUpdate(), List.of(1, 2, 4, 5, 6), 4, 2, 1, 1);
    }

    @Test
    public void testCriteria() {
        assertDelete(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaDelete<DeletePerson> delete = cb.createCriteriaDelete(DeletePerson.class);
            Root<DeletePerson> person = delete.from(DeletePerson.class);
            delete.where(cb.isNotEmpty(person.<Set<String>>get("tags")));
            return em.createQuery(delete).executeUpdate();
        }, List.of(4, 5, 6), 0, 1, 1, 0);
    }

    /** The table name in the SQL fragment is not in the same case as in the mapping. */
    @Test
    public void testSqlFragment() {
        // Table names can be case-sensitive on MySQL.
        assumeNoTemporaryTables(emf);
        assertDelete("DELETE FROM DeletePerson p WHERE SQL('(SELECT COUNT(*) FROM delete_tag x WHERE x.DELETEPERSON_ID = ?)', p.id) > 0",
                List.of(4, 5, 6), 0, 1, 1, 0);
    }

    /** The options of the query apply to the DELETE statements with keys, too. */
    @Test
    public void testOptions() {
        List<DatabaseCall> deletes = recordDeletes(em -> assertEquals(3, em.createQuery("DELETE FROM DeletePerson p WHERE p.tags IS NOT EMPTY")
                .setHint(QueryHints.HINT, "/* hint */").setHint(QueryHints.QUERY_TIMEOUT, 5000).executeUpdate()));
        assertTrue(deletes.stream().allMatch(delete -> delete.getQueryTimeout() == 5000));
        List<String> deletesWithKeys = deletes.stream().map(DatabaseCall::getSQLString).filter(sql -> !sql.contains("EXISTS(")).toList();
        assertFalse(deletesWithKeys.isEmpty());
        assertTrue(deletesWithKeys.toString(), deletesWithKeys.stream().allMatch(sql -> sql.contains("/* hint */")));
    }

    /** The query is prepared again when its criteria change. */
    @Test
    public void testPreparedAgain() {
        inRolledBackTransaction(em -> {
            UnitOfWork unitOfWork = em.unwrap(UnitOfWork.class);
            unitOfWork.beginEarlyTransaction();
            DeleteAllQuery query = new DeleteAllQuery(DeletePerson.class);
            query.setShouldDeferExecutionInUOW(false);
            ExpressionBuilder person = query.getExpressionBuilder();
            List<Expression> criteria = List.of(person.notEmpty("tags").and(person.get("id").lessThan(2)),
                    person.notEmpty("tags").and(person.get("id").lessThan(3)), person.get("id").lessThan(5), person.notEmpty("tags"));
            List<Integer> deleted = new ArrayList<>();
            for (Expression expression : criteria) {
                query.setSelectionCriteria(expression);
                deleted.add((Integer) unitOfWork.executeQuery(query));
            }
            assertEquals(List.of(1, 1, 2, 0), deleted);
            assertEquals(List.of(5, 6), em.createQuery("SELECT p.id FROM DeletePerson p ORDER BY p.id", Integer.class).getResultList());
        });
    }

    /** Without a transaction of the caller, all statements are executed in one transaction. */
    @Test
    public void testOwnTransaction() {
        ServerSession server = emf.unwrap(ServerSession.class);
        ClientSession client = server.acquireClientSession();
        int[] transactions = new int[1];
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void preBeginTransaction(SessionEvent event) {
                transactions[0]++;
            }
        };
        client.getEventManager().addListener(listener);
        try {
            DeleteAllQuery query = new DeleteAllQuery(DeletePerson.class);
            query.setSelectionCriteria(query.getExpressionBuilder().notEmpty("tags"));
            assertEquals(3, client.executeQuery(query));
            assertEquals(1, transactions[0]);
        } finally {
            client.getEventManager().removeListener(listener);
            client.release();
        }
    }

    /** The condition is used, and not the keys, as long as it selects the same objects. */
    @Test
    public void testUnchangedCondition() {
        for (String entity : List.of("DeletePerson", "DeleteStudent")) {
            // The second condition is also true for persons whose tags were deleted before.
            for (String condition : List.of("p.tags IS EMPTY", "'other' NOT MEMBER OF p.tags")) {
                List<DatabaseCall> deletes = recordDeletes(em -> em.createQuery("DELETE FROM " + entity + " p WHERE " + condition).executeUpdate());
                assertTrue(deletes.size() > 1);
                for (DatabaseCall delete : deletes) {
                    assertTrue(delete.getSQLString(), delete.getSQLString().contains("EXISTS("));
                }
            }
        }
    }

    /** The keys are read again to compare them, two byte[] with the same contents are the same key. */
    @Test
    public void testUnchangedUuidKeys() {
        assumeFalse("The UUID columns can't be created", emf.unwrap(ServerSession.class).getPlatform().isHSQL());
        List<DatabaseCall> deletes = recordDeletes(documentEmf, em -> {
            for (int i = 1; i <= 3; i++) {
                DeleteDocument document = new DeleteDocument();
                document.id = new UUID(i, i);
                document.pages.add("page");
                em.persist(document);
            }
            em.flush();
            em.clear();
            assertEquals(3, em.createQuery("DELETE FROM DeleteDocument d WHERE 'other' NOT MEMBER OF d.pages").executeUpdate());
            assertEquals(0, count(em, "DELETE_DOCUMENT"));
        });
        assertTrue(deletes.toString(), deletes.stream().allMatch(call -> call.getSQLString().contains("DELETE_PAGE")));
    }

    /** The statement with the keys only deletes rows of the tenant. */
    @Test
    public void testTenant() {
        List<DatabaseCall> deletes = recordDeletes(tenantEmf, em -> {
            for (int i = 1; i <= 2; i++) {
                DeleteNote note = new DeleteNote();
                note.id = i;
                if (i == 1) {
                    note.lines.add("line");
                }
                em.persist(note);
            }
            assertEquals(1, em.createQuery("DELETE FROM DeleteNote n WHERE n.lines IS NOT EMPTY").executeUpdate());
            assertEquals(List.of(2), em.createQuery("SELECT n.id FROM DeleteNote n", Integer.class).getResultList());
        });
        String deleteNotes = deletes.get(deletes.size() - 1).getSQLString();
        assertFalse(deleteNotes, deleteNotes.contains("EXISTS"));
        assertTrue(deleteNotes, deleteNotes.contains("NOTE_TENANT"));
    }

    /** After the tags were deleted, the condition selects the same number of persons, but other ones. */
    @Test
    public void testSameNumberOfOtherObjects() {
        assertDelete("DELETE FROM DeletePerson p WHERE p.id < 4 AND p.tags IS NOT EMPTY"
                + " OR p.id > 3 AND NOT EXISTS (SELECT q.id FROM DeletePerson q JOIN q.tags t)", List.of(4, 5, 6), 0, 1, 1, 0);
    }

    /** A prepared query has no descriptor after it was serialized. */
    @Test
    public void testSerializedQuery() throws Exception {
        ServerSession server = emf.unwrap(ServerSession.class);
        DeleteAllQuery query = new DeleteAllQuery(DeletePerson.class);
        query.setSelectionCriteria(query.getExpressionBuilder().notEmpty("tags"));
        query.checkPrepare(server, new DatabaseRecord());
        query.setSession(null);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(query);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(3, server.executeQuery((DeleteAllQuery) in.readObject()));
        }
        inRolledBackTransaction(em -> assertEquals(List.of(4, 5, 6),
                em.createQuery("SELECT p.id FROM DeletePerson p ORDER BY p.id", Integer.class).getResultList()));
    }

    /** The transaction of the query must not be the one of a client session, which may use the same connection. */
    @Test
    public void testServerSession() {
        ServerSession server = emf.unwrap(ServerSession.class);
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        client.executeNonSelectingCall(new SQLCall("INSERT INTO DELETE_CITY (ID) VALUES (2)"));
        assertEquals(0, server.executeQuery(deleteQuery(builder -> builder.notEmpty("tags").and(builder.get("id").equal(99)))));
        assertTrue(client.isInTransaction());
        client.rollbackTransaction();
        client.release();
        inRolledBackTransaction(em -> assertEquals(1, count(em, "DELETE_CITY")));
    }

    /** Statements in a batch have no row count, but the query returns it, and decides with it whether to read the keys again. */
    @Test
    public void testBatchWriting() {
        withBatchWriting(bind -> {
            ServerSession server = emf.unwrap(ServerSession.class);
            assertEquals(0, server.executeQuery(bind(bind, deleteQuery(builder -> builder.notEmpty("tags").and(builder.get("id").equal(99))))));
            assertEquals(0, server.executeQuery(bind(bind, deleteQuery(builder -> builder.isEmpty("tags").and(builder.get("id").equal(99))))));
            assertEquals(3, server.executeQuery(bind(bind, deleteQuery(builder -> builder.notEmpty("tags")))));
            inRolledBackTransaction(em -> {
                assertEquals(List.of(4, 5, 6), em.createQuery("SELECT p.id FROM DeletePerson p ORDER BY p.id", Integer.class).getResultList());
                UnitOfWork unitOfWork = em.unwrap(UnitOfWork.class);
                unitOfWork.beginEarlyTransaction();
                DeleteAllQuery query = bind(bind, deleteQuery(builder -> builder.isEmpty("tags").and(builder.get("id").greaterThan(4))));
                query.setShouldDeferExecutionInUOW(false);
                assertEquals(2, unitOfWork.executeQuery(query));
                assertEquals(1, count(em, "DELETE_PERSON"));
            });
            tearDown();
            setUp();
        });
    }

    /** An update of two tables, each with a value of the other one, uses temporary tables on some databases. */
    @Test
    public void testBatchWritingOfUpdate() {
        emf.runInTransaction(em -> {
            // The cache keeps the cars, other tests create vehicles of another class with lower ids.
            for (int i = 5001; i <= 5003; i++) {
                DeleteCar car = new DeleteCar();
                car.id = i;
                car.maxSpeed = i;
                car.cylinders = i;
                em.persist(car);
            }
        });
        ServerSession server = emf.unwrap(ServerSession.class);
        withBatchWriting(bind -> {
            for (int id : List.of(5001, 5099)) {
                UpdateAllQuery query = bind(bind, new UpdateAllQuery(DeleteCar.class));
                ExpressionBuilder car = query.getExpressionBuilder();
                query.setSelectionCriteria(car.get("id").greaterThan(id));
                query.addUpdate("maxSpeed", car.get("cylinders"));
                query.addUpdate("cylinders", car.get("maxSpeed"));
                assertEquals(id == 5001 ? 2 : 0, server.executeQuery(query));
            }
        });
    }

    /** Execute the action with each kind of batch writing, with and without parameters. */
    private void withBatchWriting(Consumer<Boolean> action) {
        DatabasePlatform platform = emf.unwrap(ServerSession.class).getPlatform();
        boolean usesBatchWriting = platform.usesBatchWriting();
        boolean usesJdbcBatchWriting = platform.usesJDBCBatchWriting();
        platform.setUsesBatchWriting(true);
        try {
            for (boolean jdbc : List.of(true, false)) {
                platform.setUsesJDBCBatchWriting(jdbc);
                action.accept(true);
                action.accept(false);
            }
        } finally {
            platform.setUsesBatchWriting(usesBatchWriting);
            platform.setUsesJDBCBatchWriting(usesJdbcBatchWriting);
        }
    }

    private static <T extends DatabaseQuery> T bind(boolean bind, T query) {
        query.setShouldBindAllParameters(bind);
        return query;
    }

    /** The transaction of the server session goes on, and its rollback restores the rows. */
    @Test
    public void testTransactionOfServerSession() {
        ServerSession server = emf.unwrap(ServerSession.class);
        server.beginTransaction();
        server.executeNonSelectingCall(new SQLCall("INSERT INTO DELETE_CITY (ID) VALUES (2)"));
        assertEquals(3, server.executeQuery(deleteQuery(builder -> builder.notEmpty("tags"))));
        // The other thread may get the same connection from the pool, and must not commit it.
        CompletableFuture.supplyAsync(() -> server.executeQuery(deleteQuery(builder -> builder.isEmpty("tags").and(builder.get("id").equal(99))))).join();
        assertTrue(server.isInTransaction());
        server.rollbackTransaction();
        inRolledBackTransaction(em -> {
            assertEquals(1, count(em, "DELETE_CITY"));
            assertEquals(6, count(em, "DELETE_PERSON"));
        });
    }

    /** The statements are executed on the server session that has the class. */
    @Test
    public void testSessionBroker() {
        ServerSession server = emf.unwrap(ServerSession.class);
        SessionBroker broker = new SessionBroker();
        broker.registerSession("server", server);
        try {
            ClientSession client = server.acquireClientSession();
            client.beginTransaction();
            client.executeNonSelectingCall(new SQLCall("INSERT INTO DELETE_CITY (ID) VALUES (2)"));
            assertEquals(0, broker.executeQuery(deleteQuery(builder -> builder.notEmpty("tags").and(builder.get("id").equal(99)))));
            client.rollbackTransaction();
            client.release();
            inRolledBackTransaction(em -> assertEquals(1, count(em, "DELETE_CITY")));
            assertEquals(3, broker.executeQuery(deleteQuery(builder -> builder.notEmpty("tags"))));
        } finally {
            server.setBroker(null);
        }
    }

    /** If the query fails, all of its deletes are rolled back, but not the changes of a client session. */
    @Test
    public void testFailureOnServerSession() {
        ServerSession server = emf.unwrap(ServerSession.class);
        assumeNoTemporaryTables(emf);
        ClientSession client = server.acquireClientSession();
        client.beginTransaction();
        client.executeNonSelectingCall(new SQLCall("INSERT INTO DELETE_CITY (ID) VALUES (2)"));
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void preExecuteCall(SessionEvent event) {
                if (event.getCall() instanceof DatabaseCall call && call.getSQLString().startsWith("DELETE FROM DELETE_PERSON")) {
                    throw new IllegalStateException("expected");
                }
            }
        };
        server.getEventManager().addListener(listener);
        try {
            assertThrows(IllegalStateException.class, () -> server.executeQuery(deleteQuery(builder -> builder.notEmpty("tags"))));
        } finally {
            server.getEventManager().removeListener(listener);
        }
        client.commitTransaction();
        client.release();
        inRolledBackTransaction(em -> {
            assertEquals(2, count(em, "DELETE_CITY"));
            assertEquals(6, count(em, "DELETE_TAG"));
            assertEquals(6, count(em, "DELETE_PERSON"));
        });
        assertEquals(3, server.executeQuery(deleteQuery(builder -> builder.notEmpty("tags"))));
    }

    /** An exception while the connection is released must not hide the one of the statement. */
    @Test
    public void testFailureOfRelease() {
        assumeNoTemporaryTables(emf);
        ServerSession server = emf.unwrap(ServerSession.class);
        IllegalStateException failure = new IllegalStateException("statement");
        boolean[] failed = new boolean[1];
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void preExecuteCall(SessionEvent event) {
                if (event.getCall() instanceof DatabaseCall call && call.getSQLString().startsWith("DELETE FROM DELETE_PERSON")) {
                    failed[0] = true;
                    throw failure;
                }
            }

            @Override
            public void preReleaseConnection(SessionEvent event) {
                if (failed[0]) {
                    failed[0] = false;
                    throw new IllegalStateException("release");
                }
            }
        };
        server.beginTransaction();
        server.getEventManager().addListener(listener);
        try {
            assertSame(failure, assertThrows(IllegalStateException.class, () -> server.executeQuery(deleteQuery(builder -> builder.notEmpty("tags")))));
            assertEquals(1, failure.getSuppressed().length);
        } finally {
            server.getEventManager().removeListener(listener);
            server.rollbackTransaction();
        }
    }

    private static DeleteAllQuery deleteQuery(Function<ExpressionBuilder, Expression> criteria) {
        DeleteAllQuery query = new DeleteAllQuery(DeletePerson.class);
        query.setSelectionCriteria(criteria.apply(query.getExpressionBuilder()));
        return query;
    }

    /** The collection tables of a subclass must be emptied, too, if it has no other table of its own. */
    @Test
    public void testSingleTableSubclass() {
        emf.runInTransaction(em -> {
            for (int i = 1; i <= 4; i++) {
                DeleteAnimal animal = i == 4 ? new DeleteAnimal() : new DeleteDog();
                animal.id = i;
                animal.name = "name" + i;
                if (i != 3) {
                    animal.foods.add("food");
                }
                if (animal instanceof DeleteDog dog) {
                    dog.tricks.add("trick");
                    dog.code = "code" + i;
                    dog.commands.add("command");
                    dog.friends.add(em.find(DeleteCity.class, 1));
                }
                em.persist(animal);
            }
        });
        assertDeleteAnimals("DELETE FROM DeleteAnimal a WHERE a.foods IS NOT EMPTY", 1, 0, 1);
        assertDeleteAnimals("DELETE FROM DeleteMammal a WHERE a.foods IS NOT EMPTY", 2, 1, 1);
        assertDeleteAnimals("DELETE FROM DeleteDog a WHERE a.tricks IS NOT EMPTY", 1, 1, 0);
        assertDeleteAnimals("DELETE FROM DeleteAnimal a WHERE a.name = 'name1'", 3, 2, 2);
        assertDeleteAnimals("DELETE FROM DeleteAnimal a WHERE a.foods IS EMPTY", 3, 3, 2);
        assertDeleteAnimals("DELETE FROM DeleteAnimal a WHERE a.foods IS EMPTY AND a.id = 1", 4, 3, 3);
        assertDeleteAnimals("DELETE FROM DeleteAnimal", 0, 0, 0);
        assertDeleteAnimals("DELETE FROM DeleteMammal", 1, 1, 0);
    }

    private void assertDeleteAnimals(String jpql, int animals, int foods, int tricks) {
        inRolledBackTransaction(em -> {
            assertEquals(jpql, 4 - animals, em.createQuery(jpql).executeUpdate());
            assertEquals(jpql, animals, count(em, "DELETE_ANIMAL"));
            assertEquals(jpql, foods, count(em, "DELETE_FOOD"));
            assertEquals(jpql, tricks, count(em, "DELETE_TRICK"));
            assertEquals(jpql, tricks, count(em, "DELETE_FRIEND"));
            assertEquals(jpql, tricks, count(em, "DELETE_COMMAND"));
        });
    }

    /** Objects of other classes in the same table have the same values in the column that a collection refers to. */
    @Test
    public void testSameValueInOtherClass() {
        emf.runInTransaction(em -> {
            for (int i = 1; i <= 4; i++) {
                DeleteAnimal animal = i == 1 ? new DeleteAnimal() : i == 2 ? new DeleteMammal() : i == 3 ? new DeleteDog() : new DeleteTerrier();
                animal.id = i;
                animal.tag = i == 4 ? "other" : "same";
                if (i > 2) {
                    ((DeleteDog) animal).toys.add("toy");
                    animal.foods.add("food");
                }
                em.persist(animal);
            }
        });
        assertDeleteToys("DELETE FROM DeleteAnimal a WHERE a.foods IS EMPTY", 2, 2);
        assertDeleteToys("DELETE FROM DeleteMammal a WHERE a.foods IS EMPTY", 1, 2);
        assertDeleteToys("DELETE FROM DeleteAnimal a WHERE a.id < 3", 2, 2);
        assertDeleteToys("DELETE FROM DeleteAnimal a WHERE a.foods IS NOT EMPTY", 2, 0);
        assertDeleteToys("DELETE FROM DeleteDog a WHERE a.foods IS NOT EMPTY", 2, 0);
        assertDeleteToys("DELETE FROM DeleteDog a WHERE a.toys IS NOT EMPTY AND a.id = 4", 1, 1);
        assertDeleteToys("DELETE FROM DeleteTerrier a WHERE a.foods IS NOT EMPTY", 1, 1);
        assertDeleteToys("DELETE FROM DeleteMammal", 3, 0);
    }

    private void assertDeleteToys(String jpql, int deleted, int toys) {
        inRolledBackTransaction(em -> {
            assertEquals(jpql, deleted, em.createQuery(jpql).executeUpdate());
            assertEquals(jpql, 4 - deleted, count(em, "DELETE_ANIMAL"));
            assertEquals(jpql, toys, count(em, "DELETE_TOY"));
        });
    }

    /** Subclass objects that the additional criteria of the deleted class exclude keep their collections. */
    @Test
    public void testAdditionalCriteriaOfDeletedClass() {
        for (String condition : List.of("", " WHERE a.id > 0", " WHERE a.marks IS EMPTY", " WHERE SIZE(a.marks) = 0",
                " WHERE NOT EXISTS (SELECT b FROM DeleteFiltered b WHERE b.id = a.id + 100)")) {
            inRolledBackTransaction(em -> {
                DeleteFilteredDog[] dogs = {new DeleteFilteredDog(), new DeleteFilteredDog(), new DeleteFilteredPuppy()};
                for (int i = 0; i < dogs.length; i++) {
                    dogs[i].id = i + 1;
                    dogs[i].code = "c" + i;
                    dogs[i].archived = i == 0;
                    dogs[i].tricks.add("trick");
                    dogs[i].toys.add("toy");
                    em.persist(dogs[i]);
                }
                em.flush();
                // The criteria of the puppies have a parameter that is never set.
                assertEquals(2, em.createQuery("DELETE FROM DeleteFiltered a" + condition).executeUpdate());
                assertEquals(1, count(em, "DELETE_FILTERED"));
                assertEquals(1, count(em, "DELETE_FILTERED_TRICK"));
                assertEquals(1, count(em, "DELETE_FILTERED_TOY"));
            });
        }
    }

    /** An object of the parent class has the same id as an object of another entity, which uses the table of a subclass. */
    @Test
    public void testSharedCollectionTable() {
        inRolledBackTransaction(em -> {
            DeleteAnimal animal = new DeleteAnimal();
            animal.id = 1;
            em.persist(animal);
            DeleteActor actor = new DeleteActor();
            actor.id = 1;
            actor.tricks.add("trick");
            em.persist(actor);
            em.flush();
            assertEquals(1, em.createQuery("DELETE FROM DeleteAnimal a WHERE a.foods IS EMPTY").executeUpdate());
            assertEquals(1, count(em, "DELETE_TRICK"));
        });
    }

    /** Two subclasses have the same table and the same value in it. The type is in the table of the superclass. */
    @Test
    public void testSameValueInSameTable() {
        emf.runInTransaction(em -> {
            DeleteSchool school = new DeleteSchool();
            school.id = 1;
            school.code = "same";
            school.lessons.add("lesson");
            em.persist(school);
            DeleteCollege college = new DeleteCollege();
            college.id = 2;
            college.code = "same";
            college.lectures.add("lecture");
            em.persist(college);
        });
        for (int id : List.of(1, 2)) {
            for (String condition : List.of("p.id = " + id, "EXISTS (SELECT s FROM DeletePlace s WHERE s.id = p.id AND s.id = " + id + ")")) {
                inRolledBackTransaction(em -> {
                    assertEquals(1, em.createQuery("DELETE FROM DeletePlace p WHERE " + condition).executeUpdate());
                    assertEquals(condition, id - 1, count(em, "DELETE_LESSON"));
                    assertEquals(condition, 2 - id, count(em, "DELETE_LECTURE"));
                    assertEquals(1, count(em, "DELETE_SCHOOL"));
                });
            }
        }
    }

    /** The keys must have the blanks at the end, some databases don't find the rows without them. */
    @Test
    public void testCharKey() {
        emf.runInTransaction(em -> {
            for (String code : List.of("cz", "sk", "at")) {
                DeleteCountry country = new DeleteCountry();
                country.code = code;
                if (!code.equals("at")) {
                    country.languages.add("language");
                }
                em.persist(country);
            }
        });
        List<DatabaseCall> deletes = recordDeletes(em -> {
            assertEquals(2, em.createQuery("DELETE FROM DeleteCountry c WHERE c.languages IS NOT EMPTY").executeUpdate());
            assertEquals(1, count(em, "DELETE_COUNTRY"));
            assertEquals(0, count(em, "DELETE_LANGUAGE"));
        });
        DatabaseCall deleteCountries = deletes.get(deletes.size() - 1);
        assertEquals(Set.of("cz   ", "sk   "), Set.copyOf(deleteCountries.getParameters()));
    }

    /** Two relationships use the same table with different columns. */
    @Test
    public void testTwoRelationshipsInOneTable() {
        for (String condition : List.of("p.tags IS NOT EMPTY", "p.followed IS NOT EMPTY OR p.followers IS NOT EMPTY AND p.id = 1")) {
            inRolledBackTransaction(em -> {
                em.find(DeletePerson.class, 1).followed.add(em.find(DeletePerson.class, 5));
                em.find(DeletePerson.class, 3).followed.add(em.find(DeletePerson.class, 2));
                em.find(DeletePerson.class, 2).followers.add(em.find(DeletePerson.class, 1));
                em.find(DeletePerson.class, 2).followed.add(em.find(DeletePerson.class, 4));
                em.flush();
                assertEquals(4, count(em, "DELETE_FOLLOWER"));
                assertEquals(3, em.createQuery("DELETE FROM DeletePerson p WHERE " + condition).executeUpdate());
                assertEquals(0, count(em, "DELETE_FOLLOWER"));
                assertEquals(List.of(4, 5, 6), em.createQuery("SELECT p.id FROM DeletePerson p ORDER BY p.id", Integer.class).getResultList());
            });
        }
    }

    /** The statement for the table of the class in the middle reads its secondary table, which is emptied before. */
    @Test
    public void testThreeLevels() {
        emf.runInTransaction(em -> {
            for (int i = 1; i <= 6; i++) {
                DeletePlace place = i % 3 == 0 ? new DeletePlace() : i % 3 == 1 ? new DeleteBuilding() : new DeleteSchool();
                place.id = i;
                if (place instanceof DeleteSchool school) {
                    school.code = "code" + i;
                    school.lessons.add("lesson" + i);
                }
                em.persist(place);
            }
        });
        inRolledBackTransaction(em -> {
            assertEquals(3, em.createQuery("DELETE FROM DeletePlace p WHERE p.id < 4").executeUpdate());
            assertEquals(List.of(4, 5, 6), em.createQuery("SELECT p.id FROM DeletePlace p ORDER BY p.id", Integer.class).getResultList());
            assertEquals(2, count(em, "DELETE_BUILDING"));
            assertEquals(2, count(em, "DELETE_ADDRESS"));
            assertEquals(1, count(em, "DELETE_SCHOOL"));
            assertEquals(1, count(em, "DELETE_LESSON"));
        });
        inRolledBackTransaction(em -> {
            assertEquals(1, em.createQuery("DELETE FROM DeleteSchool s WHERE 'lesson5' MEMBER OF s.lessons").executeUpdate());
            assertEquals(List.of(1, 2, 3, 4, 6), em.createQuery("SELECT p.id FROM DeletePlace p ORDER BY p.id", Integer.class).getResultList());
            assertEquals(1, count(em, "DELETE_LESSON"));
        });
    }

    /** Two subclasses have the same table, and collections that refer to a column of it. */
    @Test
    public void testSameTable() {
        inRolledBackTransaction(em -> {
            DeleteSchool school = new DeleteSchool();
            school.id = 1;
            school.code = "school";
            school.lessons.add("lesson");
            em.persist(school);
            DeleteCollege college = new DeleteCollege();
            college.id = 2;
            college.code = "college";
            college.lectures.add("lecture");
            em.persist(college);
            assertEquals(2, em.createQuery("DELETE FROM DeletePlace p WHERE p.id < 3").executeUpdate());
            for (String table : List.of("LESSON", "LECTURE", "SCHOOL", "PLACE")) {
                assertEquals(table, 0, count(em, "DELETE_" + table));
            }
        });
    }

    /** Two subclasses have the same secondary table. */
    @Test
    public void testSameSecondaryTable() {
        emf.runInTransaction(em -> {
            for (int i = 1; i <= 9; i++) {
                DeleteVehicle vehicle = i % 3 == 0 ? new DeleteVehicle() : i % 3 == 1 ? new DeleteCar() : new DeleteTruck();
                vehicle.id = i;
                if (vehicle instanceof DeleteTruck truck) {
                    truck.loads.add("sand");
                }
                em.persist(vehicle);
            }
        });
        inRolledBackTransaction(em -> {
            assertEquals(2, em.createQuery("DELETE FROM DeleteVehicle v WHERE v.id > 2 AND EXISTS (SELECT l FROM DeleteTruck t JOIN t.loads l WHERE t.id = v.id)").executeUpdate());
            assertEquals(List.of(1, 2, 3, 4, 6, 7, 9), em.createQuery("SELECT v.id FROM DeleteVehicle v ORDER BY v.id", Integer.class).getResultList());
            assertEquals(4, count(em, "DELETE_ENGINE"));
            assertEquals(1, count(em, "DELETE_LOAD"));
        });
        inRolledBackTransaction(em -> {
            assertEquals(9, em.createQuery("DELETE FROM DeleteVehicle v WHERE NOT EXISTS (SELECT l FROM DeleteTruck t JOIN t.loads l WHERE t.id = v.id AND l = 'coal')").executeUpdate());
            assertEquals(0, count(em, "DELETE_ENGINE"));
        });
    }

    /** Half of the orders have an item. */
    @Test
    public void testManyCompositeKeys() {
        emf.runInTransaction(em -> {
            for (int i = 0; i < 2 * ORDERS; i++) {
                DeleteOrder order = new DeleteOrder();
                order.id = new DeleteOrderId(i / 4, "shop" + i % 4);
                if (i % 2 == 0) {
                    order.items.add("item");
                }
                em.persist(order);
            }
        });
        inRolledBackTransaction(em -> {
            assertEquals(ORDERS, em.createQuery("DELETE FROM DeleteOrder o WHERE o.items IS NOT EMPTY").executeUpdate());
            assertEquals(0, count(em, "DELETE_ITEM"));
            assertEquals(ORDERS, count(em, "DELETE_ORDER"));
            assertEquals(Long.valueOf(ORDERS), em.createQuery("SELECT COUNT(o.id.number) FROM DeleteOrder o WHERE o.id.shop IN ('shop1', 'shop3')", Long.class).getSingleResult());
        });
    }

    /** All keys are in one statement, because the products refer to each other. */
    @Test
    public void testManyKeys() {
        int products = 1100;
        emf.runInTransaction(em -> {
            for (int i = 1; i <= products; i++) {
                DeleteProduct product = new DeleteProduct();
                product.id = i;
                product.code = "code" + i;
                product.labels.add("label");
                em.persist(product);
            }
        });
        List<DatabaseCall> deletes = recordDeletes(em -> {
            assertEquals(products, em.createQuery("DELETE FROM DeleteProduct p WHERE p.labels IS NOT EMPTY").executeUpdate());
            assertEquals(0, count(em, "DELETE_LABEL"));
            assertEquals(0, count(em, "DELETE_PRODUCT"));
        });
        assertEquals(1, deletes.stream().filter(call -> call.getSQLString().startsWith("DELETE FROM DELETE_PRODUCT ")).count());
        // The condition still selects the same products after the labels were deleted.
        deletes = recordDeletes(em -> assertEquals(products,
                em.createQuery("DELETE FROM DeleteProduct p WHERE 'other' NOT MEMBER OF p.labels").executeUpdate()));
        assertTrue(deletes.toString(), deletes.stream().allMatch(call -> call.getSQLString().contains("DELETE_LABEL")));
    }

    /** All keys are in one statement, because the trucks, a subclass, refer to vehicles. */
    @Test
    public void testManyKeysOfSubclass() {
        int trucks = 1100;
        emf.runInTransaction(em -> {
            for (int i = 1; i <= trucks; i++) {
                DeleteTruck truck = new DeleteTruck();
                truck.id = i;
                truck.loads.add("sand");
                em.persist(truck);
            }
        });
        List<DatabaseCall> deletes = recordDeletes(em -> assertEquals(trucks,
                em.createQuery("DELETE FROM DeleteVehicle v WHERE EXISTS (SELECT l FROM DeleteTruck t JOIN t.loads l WHERE t.id = v.id)").executeUpdate()));
        assertEquals(1, deletes.stream().filter(call -> call.getSQLString().startsWith("DELETE FROM DELETE_VEHICLE ")).count());
    }

    /** The collection table refers to a column that isn't the primary key. */
    @Test
    public void testReferenceToOtherColumn() {
        emf.runInTransaction(em -> {
            for (int i = 1; i <= 3; i++) {
                DeleteProduct product = new DeleteProduct();
                product.id = i;
                product.code = i == 3 ? null : "code" + i;
                if (i == 1) {
                    product.labels.add("label");
                }
                em.persist(product);
            }
        });
        inRolledBackTransaction(em -> {
            assertEquals(1, em.createQuery("DELETE FROM DeleteProduct p WHERE p.labels IS NOT EMPTY").executeUpdate());
            assertEquals(0, count(em, "DELETE_LABEL"));
            assertEquals(List.of(2, 3), em.createQuery("SELECT p.id FROM DeleteProduct p ORDER BY p.id", Integer.class).getResultList());
        });
        inRolledBackTransaction(em -> {
            assertEquals(2, em.createQuery("DELETE FROM DeleteProduct p WHERE p.labels IS EMPTY").executeUpdate());
            assertEquals(1, count(em, "DELETE_LABEL"));
        });
    }

    private void assertDelete(String jpql, List<Integer> remaining, int tags, int phones, int visits, int courses) {
        assertDelete(em -> em.createQuery(jpql).executeUpdate(), remaining, tags, phones, visits, courses);
    }

    /** Check the row count, the ids of the remaining persons and the number of rows in the other tables. */
    private void assertDelete(ToIntFunction<EntityManager> delete, List<Integer> remaining, int tags, int phones, int visits, int courses) {
        inRolledBackTransaction(em -> {
            int deleted = delete.applyAsInt(em);
            assertEquals(remaining, em.createQuery("SELECT p.id FROM DeletePerson p ORDER BY p.id", Integer.class).getResultList());
            assertEquals(6 - remaining.size(), deleted);
            assertEquals(remaining.stream().filter(id -> id % 2 == 1).count(), count(em, "DELETE_STUDENT"));
            assertEquals(tags, count(em, "DELETE_TAG"));
            assertEquals(phones, count(em, "DELETE_PHONE"));
            assertEquals(visits, count(em, "DELETE_VISIT"));
            assertEquals(courses, count(em, "DELETE_COURSE"));
        });
    }

    /** Return the DELETE statements that the action executes. */
    private List<DatabaseCall> recordDeletes(Consumer<EntityManager> action) {
        return recordDeletes(emf, action);
    }

    private static List<DatabaseCall> recordDeletes(EntityManagerFactory emf, Consumer<EntityManager> action) {
        // The statements are different with temporary tables.
        assumeNoTemporaryTables(emf);
        ServerSession server = emf.unwrap(ServerSession.class);
        List<DatabaseCall> deletes = new ArrayList<>();
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void preExecuteCall(SessionEvent event) {
                if (event.getCall() instanceof DatabaseCall call && call.getSQLString().startsWith("DELETE")) {
                    deletes.add(call);
                }
            }
        };
        server.getEventManager().addListener(listener);
        try {
            inRolledBackTransaction(emf, action);
        } finally {
            server.getEventManager().removeListener(listener);
        }
        return deletes;
    }

    /** Skip the test on databases where a bulk delete always uses a temporary table, such as MySQL. */
    private static void assumeNoTemporaryTables(EntityManagerFactory emf) {
        assumeFalse(emf.unwrap(ServerSession.class).getPlatform().shouldAlwaysUseTempStorageForModifyAll());
    }

    private void inRolledBackTransaction(Consumer<EntityManager> action) {
        inRolledBackTransaction(emf, action);
    }

    private static void inRolledBackTransaction(EntityManagerFactory emf, Consumer<EntityManager> action) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                action.accept(em);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    private static int count(EntityManager em, String table) {
        return ((Number) em.createNativeQuery("SELECT COUNT(*) FROM " + table).getSingleResult()).intValue();
    }
}
