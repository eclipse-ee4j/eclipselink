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

package org.eclipse.persistence.jpa.test.mapping;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.sessions.CollectionChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.framework.SQLCallListener;
import org.eclipse.persistence.jpa.test.mapping.model.OrderedFlushChild;
import org.eclipse.persistence.jpa.test.mapping.model.OrderedFlushOwner;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.sessions.coordination.MergeChangeSetCommand;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Changes after a flush must reach the shared cache as well as the database. */
@RunWith(EmfRunner.class)
public class TestOrderedCollectionFlush {
    @Emf(name = "orderedFlush", createTables = DDLGen.DROP_CREATE,
            classes = {OrderedFlushOwner.class, OrderedFlushChild.class},
            properties = @Property(name = PersistenceUnitProperties.WEAVING, value = "false"))
    private EntityManagerFactory emf;

    @Emf(name = "isolatedOrderedFlush", createTables = DDLGen.NONE,
            classes = {OrderedFlushOwner.class, OrderedFlushChild.class}, properties = {
            @Property(name = PersistenceUnitProperties.WEAVING, value = "false"),
            @Property(name = PersistenceUnitProperties.CACHE_SHARED_DEFAULT, value = "false")})
    private EntityManagerFactory isolatedEmf;

    @Emf(name = "orderedFlushReceiver", createTables = DDLGen.NONE,
            classes = {OrderedFlushOwner.class, OrderedFlushChild.class},
            properties = @Property(name = PersistenceUnitProperties.WEAVING, value = "false"))
    private EntityManagerFactory receiver;

    @SQLCallListener(name = "orderedFlush")
    private List<String> sql;

    @SQLCallListener(name = "orderedFlushReceiver")
    private List<String> receiverSql;

    /** Deploy the schema before using the isolated persistence unit. */
    @Before
    public void initializeSchema() {
        emf.createEntityManager().close();
        for (EntityManagerFactory factory : List.of(emf, isolatedEmf)) {
            assertTrue(factory.unwrap(JpaEntityManagerFactory.class).getServerSession()
                    .getDescriptor(OrderedFlushOwner.class).getObjectChangePolicy().isDeferredChangeDetectionPolicy());
        }
    }

    /** Control without an intermediate flush. */
    @Test
    public void noIntermediateFlush() {
        run(emf, "owner", false, false, "", "AB");
    }

    /** Control without ordered-list metadata. */
    @Test
    public void unorderedControl() {
        run(emf, "unorderedOwner", false, false, "", "A", "AB");
    }

    /** The reporter's sequences, including the no-flush control. */
    @Test
    public void additionsAcrossFlushes() {
        scenarios("", "A", "AB");
        scenarios("", "AB", "ABC");
        scenarios("", "A", "AB", "ABC");
        scenarios("", "AB");
    }

    /** Additions must be positioned relative to earlier additions and removals. */
    @Test
    public void insertionsAndRemovals() {
        scenarios("CE", "ACE", "ABCDE");
        scenarios("ACE", "ABCE", "BDE");
        scenarios("ABCDE", "BDE", "DE");
    }

    /** A later removal cancels a flushed addition. */
    @Test
    public void addThenRemove() {
        scenarios("C", "AC", "C");
        scenarios("C", "ABC", "BC");
    }

    /** Reattach the same entity rather than creating another one with its name. */
    @Test
    public void removeThenReadd() {
        scenarios("ABC", "AC", "ABC");
        scenarios("ABC", "", "ABC");
    }

    /** Empty flushes must preserve earlier ordered changes. */
    @Test
    public void unchangedFlushes() {
        scenarios("", "A", "A", "AB");
    }

    /** Persistent list positions exercise moves in both directions. */
    @Test
    public void movesAcrossFlushes() {
        run(emf, "indexedOwner", false, false, "ABCDE", "CEABD", "DBEAC");
        run(emf, "indexedOwner", false, false, "ABC", "CAB", "ABC");
    }

    /** AUTO queries flush pending changes just like explicit flush. */
    @Test
    public void automaticFlush() {
        run(emf, "owner", true, false, "", "A", "AB", "ABC");
    }

    /** Controls for the shared-cache boundary reported in the issue. */
    @Test
    public void cacheDisabled() {
        run(isolatedEmf, "owner", false, false, "", "A", "AB");
    }

    /** Also run on the combined #2899/#2967 configuration. */
    @Test
    public void inspectBetweenFlushes() {
        run(emf, "owner", false, true, "AC", "ABC", "BC", "ABCD");
    }

    /** Transport must retain the removal when net membership cancels across flushes. */
    @Test
    public void coordinatedRemoveThenReadd() throws Exception {
        for (String kind : List.of("owner", "indexedOwner")) {
            coordinate(kind, ReceiverState.MATCHING, "AB", "B", "AB");
            coordinate(kind, ReceiverState.MATCHING, "ABC", "", "ABC");
        }
    }

    /** Both a single record and a composed record retain their original removal indices. */
    @Test
    public void coordinatedRemovals() throws Exception {
        for (String kind : List.of("owner", "indexedOwner")) {
            coordinate(kind, ReceiverState.MATCHING, "ABC", "AC");
            coordinate(kind, ReceiverState.MATCHING, "ABCDE", "BCDE", "BDE");
        }
    }

    /** Transported moves must remove the original positions before inserting final positions. */
    @Test
    public void coordinatedMoves() throws Exception {
        coordinate("indexedOwner", ReceiverState.MATCHING, "ABCDE", "CEABD", "DBEAC");
        coordinate("indexedOwner", ReceiverState.MATCHING, "ABC", "CAB", "ABC");
    }

    @Test
    public void coordinatedWrongPositionInvalidatesOwner() throws Exception {
        for (String kind : List.of("owner", "indexedOwner")) {
            coordinate(kind, ReceiverState.WRONG_POSITION, "AB", "B", "AB");
        }
    }

    @Test
    public void coordinatedShortReceiverInvalidatesOwner() throws Exception {
        for (String kind : List.of("owner", "indexedOwner")) {
            coordinate(kind, ReceiverState.TOO_SHORT, "AB", "B", "AB");
        }
    }

    @Test
    public void coordinatedMissingMemberInvalidatesOwner() throws Exception {
        for (String kind : List.of("owner", "indexedOwner")) {
            coordinate(kind, ReceiverState.MISSING_MEMBER, "AB", "B", "AB");
        }
    }

    private void scenarios(String initial, String... states) {
        for (String kind : List.of("owner", "indexedOwner", "unorderedOwner")) {
            run(emf, kind, false, false, initial, states);
        }
    }

    private void run(EntityManagerFactory factory, String kind, boolean queryFlush,
                     boolean inspect, String initial, String... states) {
        Long id;
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            OrderedFlushOwner owner = new OrderedFlushOwner();
            em.persist(owner);
            change(em, owner, kind, initial, new ArrayList<>());
            em.getTransaction().commit();
            id = owner.getId();
        }
        // Populate the shared collection before the transaction that changes it.
        try (EntityManager em = factory.createEntityManager()) {
            em.find(OrderedFlushOwner.class, id).children(kind).size();
        }
        try (EntityManager em = factory.createEntityManager()) {
            try {
                em.getTransaction().begin();
                OrderedFlushOwner owner = em.find(OrderedFlushOwner.class, id);
                List<OrderedFlushChild> known = new ArrayList<>(owner.children(kind));
                for (int i = 0; i < states.length; i++) {
                    change(em, owner, kind, states[i], known);
                    if (inspect) {
                        UnitOfWork uow = em.unwrap(UnitOfWork.class);
                        uow.hasChanges();
                        uow.getCurrentChanges();
                        uow.hasChanges();
                    }
                    if (i + 1 < states.length) {
                        if (queryFlush) {
                            em.createQuery("select count(o) from OrderedFlushOwner o", Long.class).getSingleResult();
                        } else {
                            em.flush();
                        }
                    }
                }
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        List<String> expected = states[states.length - 1].chars().mapToObj(c -> String.valueOf((char)c)).toList();
        String context = kind + ": " + initial + " -> " + List.of(states);
        sql.clear();
        try (EntityManager em = factory.createEntityManager()) {
            List<String> cached = em.find(OrderedFlushOwner.class, id).children(kind).stream()
                    .map(OrderedFlushChild::getName).toList();
            if (factory == emf) {
                assertTrue(context + " should use the shared cache: " + sql, sql.isEmpty());
            }
            assertEquals(context + " shared cache", kind.equals("unorderedOwner") ? expected.stream().sorted().toList() : expected,
                    kind.equals("unorderedOwner") ? cached.stream().sorted().toList() : cached);
            List<String> database = em.createQuery("select c.name from OrderedFlushChild c where c."
                    + kind + ".id = :id order by c.name", String.class).setParameter("id", id).getResultList();
            assertEquals(context + " database", expected.stream().sorted().toList(), database);
        }
        factory.getCache().evict(OrderedFlushOwner.class, id);
        try (EntityManager em = factory.createEntityManager()) {
            List<String> reloaded = em.find(OrderedFlushOwner.class, id).children(kind).stream()
                    .map(OrderedFlushChild::getName).toList();
            assertEquals(context + " reload", kind.equals("unorderedOwner") ? expected.stream().sorted().toList() : expected,
                    kind.equals("unorderedOwner") ? reloaded.stream().sorted().toList() : reloaded);
        }
    }

    private void coordinate(String kind, ReceiverState receiverState, String initial, String... states) throws Exception {
        ServerSession source = emf.unwrap(JpaEntityManagerFactory.class).getServerSession();
        ServerSession target = receiver.unwrap(JpaEntityManagerFactory.class).getServerSession();
        assertNotSame(source, target);
        for (ServerSession session : List.of(source, target)) {
            assertTrue(session.getDescriptor(OrderedFlushOwner.class).getObjectChangePolicy().isDeferredChangeDetectionPolicy());
            assertEquals(ClassDescriptor.SEND_OBJECT_CHANGES,
                    session.getDescriptor(OrderedFlushOwner.class).getCacheSynchronizationType());
        }
        Long id;
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            OrderedFlushOwner owner = new OrderedFlushOwner();
            em.persist(owner);
            change(em, owner, kind, initial, new ArrayList<>());
            em.getTransaction().commit();
            id = owner.getId();
        }
        for (EntityManagerFactory factory : List.of(emf, receiver)) {
            try (EntityManager em = factory.createEntityManager()) {
                assertEquals(names(initial), childNames(em.find(OrderedFlushOwner.class, id), kind));
            }
        }
        OrderedFlushOwner cached = (OrderedFlushOwner) target.getIdentityMapAccessor()
                .getFromIdentityMap(id, OrderedFlushOwner.class);
        assertNotNull(cached);
        OrderedFlushChild removedMember = cached.children(kind).get(0);
        switch (receiverState) {
            case WRONG_POSITION -> Collections.reverse(cached.children(kind));
            case TOO_SHORT -> cached.children(kind).clear();
            case MISSING_MEMBER -> target.getIdentityMapAccessor().removeFromIdentityMap(removedMember);
            default -> { }
        }
        assertEquals(receiverState != ReceiverState.MISSING_MEMBER,
                target.getIdentityMapAccessor().containsObjectInIdentityMap(removedMember));
        List<String> before = childNames(cached, kind);
        MergeChangeSetCommand command = captureChanges(em -> {
            OrderedFlushOwner owner = em.find(OrderedFlushOwner.class, id);
            List<OrderedFlushChild> known = new ArrayList<>(owner.children(kind));
            for (int i = 0; i < states.length; i++) {
                change(em, owner, kind, states[i], known);
                if (i + 1 < states.length) {
                    em.flush();
                }
            }
        }, kind, source, target);
        receiverSql.clear();
        command.executeWithSession(target);
        assertTrue("The receiver merge must not reload the database: " + receiverSql, receiverSql.isEmpty());
        List<String> expected = names(states[states.length - 1]);
        if (receiverState == ReceiverState.MATCHING) {
            assertTrue(target.getIdentityMapAccessor().isValid(cached));
            assertEquals(expected, childNames(cached, kind));
        } else {
            assertFalse(target.getIdentityMapAccessor().isValid(cached));
            assertEquals("Invalidation must abort before changing an unrelated member or inserting a duplicate",
                    before, childNames(cached, kind));
            try (EntityManager em = receiver.createEntityManager()) {
                assertEquals(expected, childNames(em.find(OrderedFlushOwner.class, id), kind));
            }
            assertFalse("Reading the invalid owner must reload it", receiverSql.isEmpty());
        }
        // Check database order independently after the direct receiver-cache assertions.
        emf.getCache().evict(OrderedFlushOwner.class, id);
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(expected, childNames(em.find(OrderedFlushOwner.class, id), kind));
        }
    }

    private MergeChangeSetCommand captureChanges(Consumer<EntityManager> work, String kind,
                                                 ServerSession source, ServerSession target) throws Exception {
        ChangeCapture capture = new ChangeCapture();
        source.getEventManager().addListener(capture);
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                capture.unitOfWork = (UnitOfWorkImpl) em.unwrap(JpaEntityManager.class).getUnitOfWork();
                work.accept(em);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        } finally {
            source.getEventManager().removeListener(capture);
        }
        assertNotNull("The commit must publish its cumulative coordination payload", capture.changes);
        CollectionChangeRecord original = collectionRecord(capture.changes, source, kind);
        List<Integer> indices = new ArrayList<>(original.getOrderedRemoveObjectIndices());
        assertFalse("This test must exercise transported removals", indices.isEmpty());
        MergeChangeSetCommand command = new MergeChangeSetCommand();
        command.setChangeSet(capture.changes);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream stream = new ObjectOutputStream(bytes)) {
            stream.writeObject(command);
        }
        try (ObjectInputStream stream = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            command = (MergeChangeSetCommand) stream.readObject();
        }
        CollectionChangeRecord transported = collectionRecord(command.getChangeSet(target), target, kind);
        assertEquals(indices, transported.getOrderedRemoveObjectIndices());
        assertEquals(indices, original.getOrderedRemoveObjectIndices());
        assertTrue(transported.getOrderedChangeObjectList().isEmpty());
        transported.getOrderedRemoveObjects().values().forEach(change -> assertNull(change.getUnitOfWorkClone()));
        transported.getOrderedAddObjects().forEach(change -> assertNull(change.getUnitOfWorkClone()));
        return command;
    }

    private CollectionChangeRecord collectionRecord(UnitOfWorkChangeSet changes, ServerSession session, String kind) {
        ObjectChangeSet owner = changes.getAllChangeSets().values().stream()
                .filter(change -> change.getClassType(session) == OrderedFlushOwner.class).findFirst().orElseThrow();
        String attribute = kind.equals("indexedOwner") ? "indexedChildren" : "children";
        return (CollectionChangeRecord) owner.getChanges().stream()
                .filter(change -> attribute.equals(change.getAttribute())).findFirst().orElseThrow();
    }

    private static List<String> names(String value) {
        return value.chars().mapToObj(c -> String.valueOf((char) c)).toList();
    }

    private static List<String> childNames(OrderedFlushOwner owner, String kind) {
        assertFalse("The cached collection must not contain null", owner.children(kind).contains(null));
        return owner.children(kind).stream().map(OrderedFlushChild::getName).toList();
    }

    private enum ReceiverState {
        MATCHING, WRONG_POSITION, TOO_SHORT, MISSING_MEMBER
    }

    private static final class ChangeCapture extends SessionEventAdapter {
        private UnitOfWorkImpl unitOfWork;
        private UnitOfWorkChangeSet changes;

        @Override
        public void postMergeUnitOfWorkChangeSet(SessionEvent event) {
            changes = ((UnitOfWorkChangeSet) event.getProperty("UnitOfWorkChangeSet"))
                    .buildCacheCoordinationMergeChangeSet(unitOfWork);
        }
    }

    private void change(EntityManager em, OrderedFlushOwner owner, String kind, String names,
                        List<OrderedFlushChild> known) {
        List<OrderedFlushChild> desired = new ArrayList<>();
        for (char name : names.toCharArray()) {
            String text = String.valueOf(name);
            OrderedFlushChild child = known.stream().filter(c -> c.getName().equals(text)).findFirst().orElse(null);
            if (child == null) {
                child = new OrderedFlushChild(text);
                em.persist(child);
                known.add(child);
            }
            child.setOwner(kind, owner);
            desired.add(child);
        }
        for (OrderedFlushChild child : owner.children(kind)) {
            if (!desired.contains(child)) {
                child.setOwner(kind, null);
            }
        }
        owner.children(kind).clear();
        owner.children(kind).addAll(desired);
    }
}
