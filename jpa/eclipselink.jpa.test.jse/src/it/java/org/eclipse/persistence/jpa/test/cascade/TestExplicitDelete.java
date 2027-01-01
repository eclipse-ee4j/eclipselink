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

package org.eclipse.persistence.jpa.test.cascade;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.CascadeType;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.config.CommitPersistPolicy;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.sessions.RepeatableWriteUnitOfWork;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A session repeatable-write unit of work keeps an explicit delete.
 * An EntityManager still restores a removed instance that a cascade-persist
 * reference points at.
 */
@RunWith(EmfRunner.class)
public class TestExplicitDelete {

    @Emf(name = "explicit-delete", createTables = DDLGen.DROP_CREATE,
            classes = { ListParent.class, ListChild.class, BidirectionalParent.class, BidirectionalChild.class,
                    MapParent.class, MapChild.class, AllParent.class, AllChild.class,
                    Pointer.class, Target.class, Basket.class, Loose.class,
                    Host.class, Guest.class, Left.class, Right.class, Bin.class, Piece.class },
            properties = @Property(name = PersistenceUnitProperties.WEAVING, value = "false"))
    private EntityManagerFactory emf;

    @Test
    public void repeatableWriteListPersistKeepsDelete() {
        storeList(1, 11, 12);
        deleteListChild(true, ReferenceMode.HARD, false, 1, 11);
        assertAbsent(ListChild.class, 11);
        assertPresent(ListChild.class, 12);
        assertPresent(ListParent.class, 1);
    }

    @Test
    public void repeatableWriteAssignSequenceKeepsDelete() {
        storeList(2, 21);
        deleteListChild(true, ReferenceMode.HARD, true, 2, 21);
        assertAbsent(ListChild.class, 21);
    }

    @Test
    public void repeatableWriteWeakReferenceKeepsDelete() {
        storeList(3, 31);
        deleteListChild(true, ReferenceMode.WEAK, true, 3, 31);
        assertAbsent(ListChild.class, 31);
    }

    @Test
    public void repeatableWriteChangedParentKeepsDelete() {
        storeList(17, 171);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            ListParent parent = (ListParent) read(uow, ListParent.class, 17);
            parent.name = "edited";
            uow.deleteObject(listChild(parent.children, 171));
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(ListChild.class, 171);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(ListParent.class, 17).name);
        }
    }

    @Test
    public void repeatableWriteCascadeAllKeepsDelete() {
        storeAll(4, 41, 42);
        deleteMember(AllParent.class, 4, 41);
        assertAbsent(AllChild.class, 41);
        assertPresent(AllChild.class, 42);
    }

    @Test
    public void repeatableWriteMapKeepsDelete() {
        storeMap(5, "keep", 51, "drop", 52);
        deleteMapChild(5, 52);
        assertAbsent(MapChild.class, 52);
        assertPresent(MapChild.class, 51);
    }

    @Test
    public void repeatableWriteManyToOneKeepsDelete() {
        storePointer(6, 61);
        deleteTarget(6, 61);
        assertAbsent(Target.class, 61);
        assertPresent(Pointer.class, 6);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(Pointer.class, 6).label);
        }
    }

    @Test
    public void repeatableWriteBidirectionalKeepsDelete() {
        storeBidirectional(7, 71);
        deleteBidirectional(7, 71);
        assertAbsent(BidirectionalChild.class, 71);
        assertPresent(BidirectionalParent.class, 7);
    }

    @Test
    public void repeatableWriteRemovedFromCollectionStaysDeleted() {
        storeList(8, 81);
        ServerSession server = emf.unwrap(ServerSession.class);
        ClientSession client = server.acquireClientSession();
        UnitOfWork uow = client.acquireRepeatableWriteUnitOfWork(ReferenceMode.HARD);
        try {
            ListParent parent = (ListParent) read(uow, ListParent.class, 8);
            ListChild child = listChild(parent.children, 81);
            parent.children.remove(child);
            uow.deleteObject(child);
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(ListChild.class, 81);
    }

    @Test
    public void repeatableWriteInsertsUncascadedNewObject() {
        storeBasket(9);
        boolean rejected = false;
        try {
            insertLoose(true, 9, 91);
        } catch (RuntimeException ex) {
            rejected = causedByIllegalState(ex);
            if (!rejected) {
                throw ex;
            }
        }
        assertTrue(rejected);
        assertAbsent(Loose.class, 91);
    }

    @Test
    public void unitOfWorkListPersistKeepsDelete() {
        storeList(10, 101, 102);
        deleteListChild(false, ReferenceMode.HARD, false, 10, 101);
        assertAbsent(ListChild.class, 101);
        assertPresent(ListChild.class, 102);
    }

    @Test
    public void unitOfWorkAssignSequenceKeepsDelete() {
        storeList(11, 111);
        deleteListChild(false, ReferenceMode.HARD, true, 11, 111);
        assertAbsent(ListChild.class, 111);
    }

    @Test
    public void unitOfWorkInsertsUncascadedNewObject() {
        storeBasket(12);
        insertLoose(false, 12, 121);
        assertPresent(Loose.class, 121);
    }

    @Test
    public void entityManagerCascadePersistRestoresRemoved() {
        emf.runInTransaction(em -> {
            ListChild child = new ListChild();
            child.id = 131;
            em.persist(child);
        });
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            ListParent parent = new ListParent();
            parent.id = 13;
            em.persist(parent);
            ListChild child = em.find(ListChild.class, 131);
            em.remove(child);
            parent.children.add(child);
            em.flush();
            assertNotNull(em.find(ListChild.class, 131));
        });
        assertPresent(ListChild.class, 131);
        assertPresent(ListParent.class, 13);
    }

    @Test
    public void entityManagerCascadePersistRestoresRemovedDirtyParent() {
        storeList(28, 281);
        emf.runInTransaction(em -> {
            ListParent parent = em.find(ListParent.class, 28);
            ListChild child = listChild(parent.children, 281);
            em.remove(child);
            parent.name = "edited";
        });
        assertPresent(ListChild.class, 281);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(ListParent.class, 28).name);
        }
    }

    @Test
    public void entityManagerPersistAfterRemoveRestores() {
        storeList(14, 141);
        emf.runInTransaction(em -> {
            ListChild child = em.find(ListChild.class, 141);
            em.remove(child);
            em.persist(child);
            em.flush();
            assertNotNull(em.find(ListChild.class, 141));
        });
        assertPresent(ListChild.class, 141);
    }

    @Test
    public void entityManagerWithoutPersistRulesKeepsDelete() {
        storeList(15, 151);
        try (EntityManager em = emf.createEntityManager(Map.of(
                EntityManagerProperties.PERSISTENCE_CONTEXT_COMMIT_WITHOUT_PERSIST_RULES, "true"))) {
            em.getTransaction().begin();
            try {
                ListParent parent = em.find(ListParent.class, 15);
                ListChild child = listChild(parent.children, 151);
                em.remove(child);
                parent.name = "edited";
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertAbsent(ListChild.class, 151);
        assertPresent(ListParent.class, 15);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(ListParent.class, 15).name);
        }
    }

    @Test
    public void entityManagerRejectsUncascadedNewObject() {
        storeBasket(16);
        boolean rejected = false;
        try {
            emf.runInTransaction(em -> {
                Basket basket = em.find(Basket.class, 16);
                Loose loose = new Loose();
                loose.id = 161;
                basket.items.add(loose);
            });
        } catch (RuntimeException ex) {
            rejected = causedByIllegalState(ex);
            if (!rejected) {
                throw ex;
            }
        }
        assertTrue(rejected);
        assertAbsent(Loose.class, 161);
    }

    @Test
    public void entityManagerExplicitKeepsDeleteAndRejectsNew() {
        storeList(40, 401);
        try (EntityManager em = emf.createEntityManager(policy(CommitPersistPolicy.Explicit))) {
            em.getTransaction().begin();
            try {
                ListParent parent = em.find(ListParent.class, 40);
                ListChild child = listChild(parent.children, 401);
                em.remove(child);
                parent.name = "edited";
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertAbsent(ListChild.class, 401);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(ListParent.class, 40).name);
        }

        storeBasket(41);
        boolean rejected = false;
        try (EntityManager em = emf.createEntityManager(policy(CommitPersistPolicy.Explicit))) {
            em.getTransaction().begin();
            try {
                Basket basket = em.find(Basket.class, 41);
                Loose loose = new Loose();
                loose.id = 411;
                basket.items.add(loose);
                em.getTransaction().commit();
            } catch (RuntimeException ex) {
                rejected = causedByIllegalState(ex);
                if (!rejected) {
                    throw ex;
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertTrue(rejected);
        assertAbsent(Loose.class, 411);
    }

    @Test
    public void entityManagerReachabilityInsertsUncascadedNew() {
        storeBasket(42);
        try (EntityManager em = emf.createEntityManager(policy(CommitPersistPolicy.Reachability))) {
            em.getTransaction().begin();
            try {
                Basket basket = em.find(Basket.class, 42);
                Loose loose = new Loose();
                loose.id = 421;
                basket.items.add(loose);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertPresent(Loose.class, 421);
    }

    @Test
    public void entityManagerFailRejectsDanglingDeleted() {
        storeBasketWithLoose(43, 431);
        boolean rejected = false;
        try (EntityManager em = emf.createEntityManager(policy(CommitPersistPolicy.Fail))) {
            em.getTransaction().begin();
            try {
                Basket basket = em.find(Basket.class, 43);
                Loose loose = basket.items.get(0);
                em.remove(loose);
                basket.name = "edited";
                em.getTransaction().commit();
            } catch (RuntimeException ex) {
                rejected = causedByIllegalState(ex);
                if (!rejected) {
                    throw ex;
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertTrue(rejected);
        assertPresent(Loose.class, 431);
        assertPresent(Basket.class, 43);
    }

    @Test
    public void entityManagerFailRejectsUnchangedHolder() {
        storeBasketWithLoose(47, 471);
        boolean rejected = false;
        try (EntityManager em = emf.createEntityManager(policy(CommitPersistPolicy.Fail))) {
            em.getTransaction().begin();
            try {
                Basket basket = em.find(Basket.class, 47);
                em.remove(basket.items.get(0));
                em.getTransaction().commit();
            } catch (RuntimeException ex) {
                rejected = causedByIllegalState(ex);
                if (!rejected) {
                    throw ex;
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertTrue(rejected);
        assertPresent(Loose.class, 471);
    }

    @Test
    public void repeatableWriteFailRejectsDanglingDeleted() {
        storeBasketWithLoose(48, 481);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        RepeatableWriteUnitOfWork uow = (RepeatableWriteUnitOfWork) client.acquireRepeatableWriteUnitOfWork(ReferenceMode.HARD);
        boolean rejected = false;
        try {
            uow.applyCommitPersistPolicy(CommitPersistPolicy.Fail);
            Basket basket = (Basket) read(uow, Basket.class, 48);
            basket.name = "edited";
            uow.deleteObject(basket.items.get(0));
            uow.commit();
        } catch (RuntimeException ex) {
            rejected = causedByIllegalState(ex);
            if (!rejected) {
                throw ex;
            }
        } finally {
            client.release();
        }
        assertTrue(rejected);
        assertPresent(Loose.class, 481);
    }

    @Test
    public void entityManagerFailCascadePersistRejectsDelete() {
        storeList(44, 441);
        boolean rejected = false;
        try (EntityManager em = emf.createEntityManager(policy(CommitPersistPolicy.Fail))) {
            em.getTransaction().begin();
            try {
                ListParent parent = em.find(ListParent.class, 44);
                em.remove(listChild(parent.children, 441));
                parent.name = "edited";
                em.getTransaction().commit();
            } catch (RuntimeException ex) {
                rejected = causedByIllegalState(ex);
                if (!rejected) {
                    throw ex;
                }
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertTrue(rejected);
        assertPresent(ListChild.class, 441);
    }

    @Test
    public void entityManagerFailHonorsPersistOnCommitFalse() {
        storeBasket(45);
        try (EntityManager em = emf.createEntityManager(Map.of(
                EntityManagerProperties.PERSISTENCE_CONTEXT_COMMIT_PERSIST_POLICY, CommitPersistPolicy.Fail,
                EntityManagerProperties.PERSISTENCE_CONTEXT_PERSIST_ON_COMMIT, "false"))) {
            em.getTransaction().begin();
            try {
                Basket basket = em.find(Basket.class, 45);
                Loose loose = new Loose();
                loose.id = 451;
                basket.items.add(loose);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
        assertAbsent(Loose.class, 451);
    }

    @Test
    public void repeatableWriteSpecUndeletesCascadePersist() {
        storeList(46, 461);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        RepeatableWriteUnitOfWork uow = (RepeatableWriteUnitOfWork) client.acquireRepeatableWriteUnitOfWork(ReferenceMode.HARD);
        try {
            uow.applyCommitPersistPolicy(CommitPersistPolicy.Spec);
            ListParent parent = (ListParent) read(uow, ListParent.class, 46);
            parent.name = "edited";
            uow.deleteObject(listChild(parent.children, 461));
            uow.commit();
        } finally {
            client.release();
        }
        assertPresent(ListChild.class, 461);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(ListParent.class, 46).name);
        }
    }

    @Test
    public void entityManagerRejectsUnknownPersistPolicy() {
        boolean rejected = false;
        try {
            emf.createEntityManager(policy("nope")).close();
        } catch (IllegalArgumentException ex) {
            rejected = true;
        }
        assertTrue(rejected);
    }

    @Test
    public void repeatableWriteWriteChangesKeepsDelete() {
        storeList(18, 181);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            ListParent parent = (ListParent) read(uow, ListParent.class, 18);
            parent.name = "edited";
            uow.deleteObject(listChild(parent.children, 181));
            uow.writeChanges();
            parent.name = "edited-again";
            uow.writeChanges();
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(ListChild.class, 181);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited-again", em.find(ListParent.class, 18).name);
        }
    }

    @Test
    public void repeatableWriteMapChangedParentKeepsDelete() {
        storeMap(19, "keep", 191, "drop", 192);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            MapParent parent = (MapParent) read(uow, MapParent.class, 19);
            parent.name = "edited";
            uow.deleteObject(parent.children.get("drop"));
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(MapChild.class, 192);
        assertPresent(MapChild.class, 191);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(MapParent.class, 19).name);
        }
    }

    @Test
    public void repeatableWriteForceWeakKeepsDelete() {
        storeList(25, 251);
        deleteListChild(true, ReferenceMode.FORCE_WEAK, true, 25, 251);
        assertAbsent(ListChild.class, 251);
    }

    @Test
    public void repeatableWriteOneToOneKeepsDelete() {
        storeHost(20, 201);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Host host = (Host) read(uow, Host.class, 20);
            host.setName("edited");
            uow.deleteObject(host.guest);
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(Guest.class, 201);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(Host.class, 20).name);
        }
    }

    @Test
    public void repeatableWriteManyToManyKeepsDelete() {
        storeLeft(21, 211, 212);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Left left = (Left) read(uow, Left.class, 21);
            left.name = "edited";
            uow.deleteObject(right(left.rights, 212));
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(Right.class, 212);
        assertPresent(Right.class, 211);
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("edited", em.find(Left.class, 21).name);
        }
    }

    @Test
    public void repeatableWriteMapInsertsUncascadedNewObject() {
        storeBin(22);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        boolean rejected = false;
        try {
            Bin bin = (Bin) read(uow, Bin.class, 22);
            Piece piece = new Piece();
            piece.id = 221;
            piece.label = "added";
            bin.pieces.put(piece.label, piece);
            uow.commit();
        } catch (RuntimeException ex) {
            rejected = causedByIllegalState(ex);
            if (!rejected) {
                throw ex;
            }
        } finally {
            client.release();
        }
        assertTrue(rejected);
        assertAbsent(Piece.class, 221);
    }

    @Test
    public void repeatableWriteMergeCloneInsertsNewObject() {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Loose loose = new Loose();
            loose.id = 231;
            uow.mergeClone(loose);
            uow.commit();
        } finally {
            client.release();
        }
        assertPresent(Loose.class, 231);
    }

    @Test
    public void repeatableWriteRegisterNewObjectInserts() {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Loose loose = new Loose();
            loose.id = 241;
            uow.registerNewObject(loose);
            uow.commit();
        } finally {
            client.release();
        }
        assertPresent(Loose.class, 241);
    }

    @Test
    public void repeatableWriteLeavesUnreachableNewObject() {
        storeBasket(27);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            read(uow, Basket.class, 27);
            Loose loose = new Loose();
            loose.id = 271;
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(Loose.class, 271);
        assertPresent(Basket.class, 27);
    }

    private void deleteListChild(boolean repeatable, ReferenceMode mode, boolean assignSequence,
            int parentId, int childId) {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, repeatable, mode);
        try {
            ListParent parent = (ListParent) read(uow, ListParent.class, parentId);
            uow.deleteObject(listChild(parent.children, childId));
            if (assignSequence) {
                uow.assignSequenceNumbers();
            }
            uow.commit();
        } finally {
            client.release();
        }
    }

    private void deleteMember(Class<?> parentType, int parentId, int childId) {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            AllParent parent = (AllParent) read(uow, parentType, parentId);
            parent.name = "edited";
            uow.deleteObject(allChild(parent.children, childId));
            uow.commit();
        } finally {
            client.release();
        }
    }

    private void deleteMapChild(int parentId, int childId) {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            MapParent parent = (MapParent) read(uow, MapParent.class, parentId);
            MapChild deleted = null;
            for (MapChild child : parent.children.values()) {
                if (child.id == childId) {
                    deleted = child;
                }
            }
            uow.deleteObject(deleted);
            uow.assignSequenceNumbers();
            uow.commit();
        } finally {
            client.release();
        }
    }

    private void deleteTarget(int pointerId, int targetId) {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Pointer pointer = (Pointer) read(uow, Pointer.class, pointerId);
            assertEquals(targetId, pointer.target.id);
            pointer.setLabel("edited");
            uow.deleteObject(pointer.target);
            uow.commit();
        } finally {
            client.release();
        }
    }

    private void deleteBidirectional(int parentId, int childId) {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            BidirectionalParent parent = (BidirectionalParent) read(uow, BidirectionalParent.class, parentId);
            parent.name = "edited";
            uow.deleteObject(bidirectionalChild(parent.children, childId));
            uow.commit();
        } finally {
            client.release();
        }
    }

    private void insertLoose(boolean repeatable, int basketId, int looseId) {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, repeatable, ReferenceMode.HARD);
        try {
            Basket basket = (Basket) read(uow, Basket.class, basketId);
            Loose loose = new Loose();
            loose.id = looseId;
            basket.items.add(loose);
            uow.commit();
        } finally {
            client.release();
        }
    }

    private UnitOfWork open(ClientSession client, boolean repeatable, ReferenceMode mode) {
        if (repeatable) {
            return client.acquireRepeatableWriteUnitOfWork(mode);
        }
        return client.acquireUnitOfWork(mode);
    }

    private static Object read(UnitOfWork uow, Class<?> type, int id) {
        return uow.readObject(type, new ExpressionBuilder().get("id").equal(id));
    }

    private void storeList(int parentId, int... childIds) {
        emf.runInTransaction(em -> {
            ListParent parent = new ListParent();
            parent.id = parentId;
            for (int childId : childIds) {
                ListChild child = new ListChild();
                child.id = childId;
                parent.children.add(child);
            }
            em.persist(parent);
        });
        emf.getCache().evictAll();
    }

    private void storeBidirectional(int parentId, int childId) {
        emf.runInTransaction(em -> {
            BidirectionalParent parent = new BidirectionalParent();
            parent.id = parentId;
            BidirectionalChild child = new BidirectionalChild();
            child.id = childId;
            child.parent = parent;
            parent.children.add(child);
            em.persist(parent);
        });
        emf.getCache().evictAll();
    }

    private void storeAll(int parentId, int... childIds) {
        emf.runInTransaction(em -> {
            AllParent parent = new AllParent();
            parent.id = parentId;
            for (int childId : childIds) {
                AllChild child = new AllChild();
                child.id = childId;
                parent.children.add(child);
            }
            em.persist(parent);
        });
        emf.getCache().evictAll();
    }

    private void storeMap(int parentId, String keepLabel, int keepId, String dropLabel, int dropId) {
        emf.runInTransaction(em -> {
            MapParent parent = new MapParent();
            parent.id = parentId;
            parent.children.put(keepLabel, mapChild(keepId, keepLabel));
            parent.children.put(dropLabel, mapChild(dropId, dropLabel));
            em.persist(parent);
        });
        emf.getCache().evictAll();
    }

    private static MapChild mapChild(int id, String label) {
        MapChild child = new MapChild();
        child.id = id;
        child.label = label;
        return child;
    }

    private void storePointer(int pointerId, int targetId) {
        emf.runInTransaction(em -> {
            Target target = new Target();
            target.id = targetId;
            Pointer pointer = new Pointer();
            pointer.id = pointerId;
            pointer.target = target;
            em.persist(pointer);
        });
        emf.getCache().evictAll();
    }

    private void storeBasket(int basketId) {
        emf.runInTransaction(em -> {
            Basket basket = new Basket();
            basket.id = basketId;
            em.persist(basket);
        });
        emf.getCache().evictAll();
    }

    private void storeBasketWithLoose(int basketId, int looseId) {
        emf.runInTransaction(em -> {
            Loose loose = new Loose();
            loose.id = looseId;
            em.persist(loose);
            Basket basket = new Basket();
            basket.id = basketId;
            basket.items.add(loose);
            em.persist(basket);
        });
        emf.getCache().evictAll();
    }

    private static Map<String, String> policy(String value) {
        return Map.of(EntityManagerProperties.PERSISTENCE_CONTEXT_COMMIT_PERSIST_POLICY, value);
    }

    private void storeHost(int hostId, int guestId) {
        emf.runInTransaction(em -> {
            Guest guest = new Guest();
            guest.id = guestId;
            Host host = new Host();
            host.id = hostId;
            host.guest = guest;
            em.persist(host);
        });
        emf.getCache().evictAll();
    }

    private void storeLeft(int leftId, int keepId, int dropId) {
        emf.runInTransaction(em -> {
            Left left = new Left();
            left.id = leftId;
            left.rights.add(right(keepId));
            left.rights.add(right(dropId));
            em.persist(left);
        });
        emf.getCache().evictAll();
    }

    private static Right right(int id) {
        Right right = new Right();
        right.id = id;
        return right;
    }

    private void storeBin(int binId) {
        emf.runInTransaction(em -> {
            Bin bin = new Bin();
            bin.id = binId;
            em.persist(bin);
        });
        emf.getCache().evictAll();
    }

    private void assertAbsent(Class<?> type, int id) {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertNull(em.find(type, id));
        }
    }

    private void assertPresent(Class<?> type, int id) {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertNotNull(em.find(type, id));
        }
    }

    private static ListChild listChild(List<ListChild> children, int id) {
        for (ListChild child : children) {
            if (child.id == id) {
                return child;
            }
        }
        throw new AssertionError(id);
    }

    private static AllChild allChild(List<AllChild> children, int id) {
        for (AllChild child : children) {
            if (child.id == id) {
                return child;
            }
        }
        throw new AssertionError(id);
    }

    private static Right right(List<Right> rights, int id) {
        for (Right right : rights) {
            if (right.id == id) {
                return right;
            }
        }
        throw new AssertionError(id);
    }

    private static BidirectionalChild bidirectionalChild(List<BidirectionalChild> children, int id) {
        for (BidirectionalChild child : children) {
            if (child.id == id) {
                return child;
            }
        }
        throw new AssertionError(id);
    }

    private static boolean causedByIllegalState(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof IllegalStateException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    @Entity(name = "ExplicitListParent")
    @jakarta.persistence.Table(name = "EXPLICIT_LIST_PARENT")
    public static class ListParent {
        @Id
        public int id;
        public String name;
        @OneToMany(cascade = CascadeType.PERSIST, fetch = FetchType.EAGER)
        @JoinColumn(name = "LIST_PARENT_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        public List<ListChild> children = new ArrayList<>();
    }

    @Entity(name = "ExplicitListChild")
    @jakarta.persistence.Table(name = "EXPLICIT_LIST_CHILD")
    public static class ListChild {
        public String marker;

        @jakarta.persistence.PrePersist
        void initializeMarker() {
            marker = "created";
        }

        @Id
        public int id;
    }

    @Entity(name = "ExplicitBiParent")
    @jakarta.persistence.Table(name = "EXPLICIT_BI_PARENT")
    public static class BidirectionalParent {
        @Id
        public int id;
        public String name;
        @OneToMany(mappedBy = "parent", cascade = CascadeType.PERSIST, fetch = FetchType.EAGER)
        public List<BidirectionalChild> children = new ArrayList<>();
    }

    @Entity(name = "ExplicitBiChild")
    @jakarta.persistence.Table(name = "EXPLICIT_BI_CHILD")
    public static class BidirectionalChild {
        @Id
        public int id;
        @ManyToOne(fetch = FetchType.EAGER)
        @JoinColumn(name = "BI_PARENT_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        public BidirectionalParent parent;
    }

    @Entity(name = "ExplicitAllParent")
    @jakarta.persistence.Table(name = "EXPLICIT_ALL_PARENT")
    public static class AllParent {
        @Id
        public int id;
        public String name;
        @OneToMany(cascade = CascadeType.ALL, fetch = FetchType.EAGER)
        @JoinColumn(name = "ALL_PARENT_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        public List<AllChild> children = new ArrayList<>();
    }

    @Entity(name = "ExplicitAllChild")
    @jakarta.persistence.Table(name = "EXPLICIT_ALL_CHILD")
    public static class AllChild {
        @Id
        public int id;
    }

    @Entity(name = "ExplicitMapParent")
    @jakarta.persistence.Table(name = "EXPLICIT_MAP_PARENT")
    public static class MapParent {
        @Id
        public int id;
        public String name;
        @OneToMany(cascade = CascadeType.ALL, fetch = FetchType.EAGER)
        @JoinColumn(name = "MAP_PARENT_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        @MapKey(name = "label")
        public Map<String, MapChild> children = new HashMap<>();
    }

    @Entity(name = "ExplicitMapChild")
    @jakarta.persistence.Table(name = "EXPLICIT_MAP_CHILD")
    public static class MapChild {
        @Id
        public int id;
        public String label;
    }

    @Entity(name = "ExplicitPointer")
    @jakarta.persistence.Table(name = "EXPLICIT_POINTER")
    // A to-one is woven for attribute change tracking. Deferred tracking
    // compares a basic field edited in the same unit of work.
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Pointer {
        @Id
        public int id;
        public String label;
        @ManyToOne(cascade = CascadeType.PERSIST, fetch = FetchType.EAGER)
        @JoinColumn(name = "TARGET_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        public Target target;

        public void setLabel(String label) {
            this.label = label;
        }
    }

    @Entity(name = "ExplicitTarget")
    @jakarta.persistence.Table(name = "EXPLICIT_TARGET")
    public static class Target {
        @Id
        public int id;
    }

    @Entity(name = "ExplicitBasket")
    @jakarta.persistence.Table(name = "EXPLICIT_BASKET")
    public static class Basket {
        @Id
        public int id;
        public String name;
        @OneToMany(fetch = FetchType.EAGER)
        @JoinColumn(name = "BASKET_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        public List<Loose> items = new ArrayList<>();
    }

    @Entity(name = "ExplicitLoose")
    @jakarta.persistence.Table(name = "EXPLICIT_LOOSE")
    public static class Loose {
        @Id
        public int id;
    }

    @Entity(name = "ExplicitHost")
    @jakarta.persistence.Table(name = "EXPLICIT_HOST")
    // A to-one is woven for attribute change tracking. Deferred tracking
    // compares a basic field edited in the same unit of work.
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Host {
        @Id
        public int id;
        public String name;
        @OneToOne(cascade = CascadeType.PERSIST, fetch = FetchType.EAGER)
        @JoinColumn(name = "GUEST_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        public Guest guest;

        public void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "ExplicitGuest")
    @jakarta.persistence.Table(name = "EXPLICIT_GUEST")
    public static class Guest {
        @Id
        public int id;
    }

    @Entity(name = "ExplicitLeft")
    @jakarta.persistence.Table(name = "EXPLICIT_LEFT")
    public static class Left {
        @Id
        public int id;
        public String name;
        @ManyToMany(cascade = CascadeType.PERSIST, fetch = FetchType.EAGER)
        @JoinTable(name = "EXPLICIT_LEFT_RIGHT",
                joinColumns = @JoinColumn(name = "LEFT_ID"),
                inverseJoinColumns = @JoinColumn(name = "RIGHT_ID"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT),
                inverseForeignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        public List<Right> rights = new ArrayList<>();
    }

    @Entity(name = "ExplicitRight")
    @jakarta.persistence.Table(name = "EXPLICIT_RIGHT")
    public static class Right {
        @Id
        public int id;
    }

    @Entity(name = "ExplicitBin")
    @jakarta.persistence.Table(name = "EXPLICIT_BIN")
    public static class Bin {
        @Id
        public int id;
        @OneToMany(fetch = FetchType.EAGER)
        @JoinColumn(name = "BIN_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        @MapKey(name = "label")
        public Map<String, Piece> pieces = new HashMap<>();
    }

    @Entity(name = "ExplicitPiece")
    @jakarta.persistence.Table(name = "EXPLICIT_PIECE")
    public static class Piece {
        @Id
        public int id;
        public String label;
    }

    @Test
    public void mergeNewDoesNotAliasCache() {
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        MapChild input = mapChild(1131, "persisted");
        try {
            uow.mergeClone(input);
            uow.commit();
        } finally {
            client.release();
        }
        input.label = "modified";
        try (EntityManager em = emf.createEntityManager()) {
            String cached = em.find(MapChild.class, 1131).label;
            String stored = (String) em.createNativeQuery("SELECT LABEL FROM EXPLICIT_MAP_CHILD WHERE ID = 1131").getSingleResult();
            assertEquals("persisted", stored);
            assertEquals("A change to the merge argument after commit reached another persistence context", stored, cached);
        }
    }

    @Test
    public void cascadePersistStillInitializesNewChild() {
        storeList(110);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            ListParent parent = (ListParent) read(uow, ListParent.class, 110);
            ListChild child = new ListChild();
            child.id = 1101;
            parent.children.add(child);
            uow.commit();
        } finally {
            client.release();
        }
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("created", em.find(ListChild.class, 1101).marker);
        }
    }

    @Test
    public void doNotInsertThroughDeletedOwner() {
        storeBasket(104);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Basket basket = (Basket) read(uow, Basket.class, 104);
            Loose loose = new Loose();
            loose.id = 1041;
            basket.items.add(loose);
            uow.deleteObject(basket);
            uow.assignSequenceNumbers();
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(Basket.class, 104);
        assertAbsent(Loose.class, 1041);
    }

    @Test
    public void cancelledNewChildIsNotInserted() {
        storeBasket(103);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Basket basket = (Basket) read(uow, Basket.class, 103);
            Loose loose = new Loose();
            loose.id = 1031;
            uow.registerNewObject(loose);
            basket.items.add(loose);
            uow.deleteObject(loose);
            uow.commit();
        } catch (RuntimeException ex) {
            if (!causedByIllegalState(ex)) {
                throw ex;
            }
        } finally {
            client.release();
        }
        assertAbsent(Loose.class, 1031);
    }

    @Test
    public void existingNonCascadedReferenceCold() {
        existingReference(107, 1071);
    }

    private void existingReference(int basketId, int childId) {
        storeBasket(basketId);
        Loose loose = new Loose();
        loose.id = childId;
        emf.runInTransaction(em -> em.persist(loose));
        emf.getCache().evictAll();
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Basket basket = (Basket) read(uow, Basket.class, basketId);
            basket.items.add(loose);
            uow.commit();
        } finally {
            client.release();
        }
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(1, em.find(Basket.class, basketId).items.size());
        }
    }

    @Test
    public void registeredExistingNonCascadedReference() {
        storeBasket(111);
        Loose loose = new Loose();
        loose.id = 1111;
        emf.runInTransaction(em -> em.persist(loose));
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            Basket basket = (Basket) read(uow, Basket.class, 111);
            basket.items.add((Loose) uow.registerExistingObject(loose));
            uow.commit();
        } finally {
            client.release();
        }
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(1, em.find(Basket.class, 111).items.size());
        }
    }

    @Test
    public void removeAfterInsertFlush() {
        storeList(112);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            ListParent parent = (ListParent) read(uow, ListParent.class, 112);
            ListChild child = new ListChild();
            child.id = 1121;
            parent.children.add(child);
            uow.writeChanges();
            uow.deleteObject(child);
            uow.writeChanges();
            parent.name = "again";
            uow.assignSequenceNumbers();
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(ListChild.class, 1121);
    }

    @Test
    public void deleteAndInsertOtherChildrenAcrossFlushes() {
        storeList(109, 1091, 1092);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        UnitOfWork uow = open(client, true, ReferenceMode.HARD);
        try {
            ListParent parent = (ListParent) read(uow, ListParent.class, 109);
            uow.deleteObject(listChild(parent.children, 1091));
            uow.writeChanges();
            ListChild child = new ListChild();
            child.id = 1093;
            parent.children.add(child);
            uow.assignSequenceNumbers();
            uow.writeChanges();
            uow.deleteObject(listChild(parent.children, 1092));
            uow.writeChanges();
            parent.name = "last";
            uow.commit();
        } finally {
            client.release();
        }
        assertAbsent(ListChild.class, 1091);
        assertAbsent(ListChild.class, 1092);
        assertPresent(ListChild.class, 1093);
    }
}
