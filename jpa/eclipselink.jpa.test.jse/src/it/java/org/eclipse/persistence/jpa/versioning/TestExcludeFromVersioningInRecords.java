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
package org.eclipse.persistence.jpa.versioning;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.ExcludedFromVersioning;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.RollbackException;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** {@code @ExcludedFromVersioning} on embedded records and on collections inside them, in woven entities. */
@RunWith(EmfRunner.class)
public class TestExcludeFromVersioningInRecords {

    @Embeddable
    public record Labels(@ElementCollection @CollectionTable(name = "EVR_LABEL") List<String> labels) {
    }

    @Embeddable
    public record Inner(@ExcludedFromVersioning @ElementCollection @CollectionTable(name = "EVR_INNER_HIDDEN") List<String> hidden,
            @ElementCollection @CollectionTable(name = "EVR_INNER_SHOWN") List<String> shown) {
    }

    @Embeddable
    public record Outer(String text,
            @ExcludedFromVersioning @ElementCollection @CollectionTable(name = "EVR_HIDDEN") List<String> hidden,
            @ElementCollection @CollectionTable(name = "EVR_SHOWN") List<String> shown,
            @Embedded Inner inner) {

        Outer withText(String text) {
            return new Outer(text, this.hidden, this.shown, this.inner);
        }
    }

    @Entity(name = "ExcludedInRecords")
    @Table(name = "EVR_OWNER")
    public static class Owner {
        @Id
        private long id;
        @Version
        private int version;
        @ExcludedFromVersioning
        @Embedded
        private Labels excluded;
        @Embedded
        private Outer outer;

        int getVersion() {
            return this.version;
        }

        Labels getExcluded() {
            return this.excluded;
        }

        Outer getOuter() {
            return this.outer;
        }

        void setOuter(Outer outer) {
            this.outer = outer;
        }
    }

    @Emf(name = "excludedInRecords", createTables = DDLGen.DROP_CREATE, classes = {Owner.class, Labels.class, Outer.class, Inner.class})
    private EntityManagerFactory emf;

    private static long nextId;
    private long id;

    @Before
    public void persistOwner() {
        this.id = ++nextId;
        Owner owner = new Owner();
        owner.id = this.id;
        owner.excluded = new Labels(new ArrayList<>());
        owner.outer = new Outer("text", new ArrayList<>(), new ArrayList<>(), new Inner(new ArrayList<>(), new ArrayList<>()));
        this.emf.runInTransaction(em -> em.persist(owner));
    }

    @Test
    public void testExcludedRecord() {
        check(0, "[x] [] [] [] []", owner -> owner.getExcluded().labels().add("x"));
    }

    @Test
    public void testExcludedCollection() {
        check(0, "[] [x] [] [] []", owner -> owner.getOuter().hidden().add("x"));
    }

    @Test
    public void testExcludedCollectionOfNestedRecord() {
        check(0, "[] [] [] [x] []", owner -> owner.getOuter().inner().hidden().add("x"));
    }

    @Test
    public void testOtherCollection() {
        check(1, "[] [] [x] [] []", owner -> owner.getOuter().shown().add("x"));
    }

    @Test
    public void testOtherCollectionOfNestedRecord() {
        check(1, "[] [] [] [] [x]", owner -> owner.getOuter().inner().shown().add("x"));
    }

    @Test
    public void testExcludedAndOtherCollection() {
        check(1, "[x] [x] [x] [] []", owner -> {
            owner.getExcluded().labels().add("x");
            owner.getOuter().hidden().add("x");
            owner.getOuter().shown().add("x");
        });
    }

    @Test
    public void testOtherAndExcludedCollection() {
        check(1, "[x] [x] [x] [] []", owner -> {
            owner.getOuter().shown().add("x");
            owner.getOuter().hidden().add("x");
            owner.getExcluded().labels().add("x");
        });
    }

    @Test
    public void testExcludedCollectionOfReplacedRecord() {
        check(1, "[] [x] [] [] []", owner -> {
            owner.setOuter(owner.getOuter().withText("changed"));
            owner.getOuter().hidden().add("x");
        });
    }

    /** The version is checked for a change that does not increment it. */
    @Test
    public void testConcurrentChange() {
        Map<String, Consumer<Owner>> changes = Map.of(
                "excluded record", owner -> owner.getExcluded().labels().add("x"),
                "excluded collection", owner -> owner.getOuter().hidden().add("x"),
                "excluded collection of a nested record", owner -> owner.getOuter().inner().hidden().add("x"));
        changes.forEach((name, change) -> {
            RollbackException failure = assertThrows(name, RollbackException.class, () -> this.emf.runInTransaction(first -> {
                Owner owner = first.find(Owner.class, this.id);
                this.emf.runInTransaction(second -> second.createNativeQuery("UPDATE EVR_OWNER SET VERSION = VERSION + 1 WHERE ID = " + this.id)
                        .executeUpdate());
                change.accept(owner);
            }));
            assertTrue(name + ": " + failure.getCause(), failure.getCause() instanceof OptimisticLockException);
            this.emf.getCache().evictAll();
        });
        check(0, "[] [] [] [] []", owner -> { });
    }

    @Test
    public void testFlushOfExcludedCollection() {
        for (LockModeType lock : List.of(LockModeType.NONE, LockModeType.OPTIMISTIC)) {
            int version = this.emf.callInTransaction(em -> em.find(Owner.class, this.id).getVersion());
            this.emf.runInTransaction(em -> {
                Owner owner = em.find(Owner.class, this.id, lock);
                owner.getOuter().hidden().add("x");
                em.flush();
                owner.getOuter().shown().add("x");
            });
            this.emf.getCache().evictAll();
            assertEquals(lock.name(), version + 1, (int) this.emf.callInTransaction(em -> em.find(Owner.class, this.id).getVersion()));
        }
    }

    private void check(int increment, String expected, Consumer<Owner> change) {
        int version = this.emf.callInTransaction(em -> em.find(Owner.class, this.id).getVersion());
        this.emf.runInTransaction(em -> {
            Owner owner = em.find(Owner.class, this.id);
            assertTrue("The entity has to be woven", owner instanceof ChangeTracker);
            change.accept(owner);
        });
        this.emf.getCache().evictAll();
        this.emf.runInTransaction(em -> {
            Owner owner = em.find(Owner.class, this.id);
            Outer outer = owner.getOuter();
            assertEquals(expected, List.copyOf(owner.getExcluded().labels()) + " " + List.copyOf(outer.hidden()) + " "
                    + List.copyOf(outer.shown()) + " " + List.copyOf(outer.inner().hidden()) + " " + List.copyOf(outer.inner().shown()));
            assertEquals(version + increment, owner.getVersion());
        });
    }
}
