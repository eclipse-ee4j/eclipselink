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

package org.eclipse.persistence.jpa.test.record;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;

/**
 * The accessor of a record can return something else than the stored value. EclipseLink copies records for its caches
 * and to detect changes. With field access, a copy must have the stored values. Components without a
 * mapping always keep their value.
 */
@RunWith(EmfRunner.class)
public class TestRecordAccessors {

    @Embeddable
    public record Label(String name, @Transient String hint) {
        @Override
        public String name() {
            return name + "!";
        }

        /** Must not be called to copy the record. */
        @Override
        public String hint() {
            throw new IllegalStateException("no hint");
        }

        String stored() {
            return name;
        }
    }

    public interface Labeled {
        Label label();

        void label(Label label);

        void other(String other);
    }

    @Entity(name = "RecLabeled")
    @Access(AccessType.FIELD)
    @Table(name = "REC_AC_LABELED")
    public static class WovenLabeled implements Labeled {
        @Id
        private long id;
        @Embedded
        private Label label;
        private String other;

        @Override
        public Label label() {
            return label;
        }

        @Override
        public void label(Label label) {
            this.label = label;
        }

        @Override
        public void other(String other) {
            this.other = other;
        }
    }

    /** Detects changes by comparison with a copy, like an entity that isn't woven. */
    @Entity(name = "RecCompared")
    @Access(AccessType.FIELD)
    @Customizer(UseConstructor.class)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @Table(name = "REC_AC_COMPARED")
    public static class ComparedLabeled implements Labeled {
        @Id
        private long id;
        @Embedded
        private Label label;
        private String other;

        public static ComparedLabeled create() {
            return new ComparedLabeled();
        }

        @Override
        public Label label() {
            return label;
        }

        @Override
        public void label(Label label) {
            this.label = label;
        }

        @Override
        public void other(String other) {
            this.other = other;
        }
    }

    public static class UseConstructor implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.getInstantiationPolicy().useMethodInstantiationPolicy("create");
        }
    }

    @Entity(name = "RecAccessorOwner")
    @Table(name = "REC_AC_OWNER")
    public static class Owner {
        @Id
        private long id;
    }

    @Embeddable
    public record Key(@Column(name = "OWNER_ID") long owner, String kind) {
        @Override
        public String kind() {
            return kind + "!";
        }
    }

    @Entity(name = "RecAccessorKeyed")
    @Access(AccessType.FIELD)
    @Customizer(KeyedUseConstructor.class)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @Table(name = "REC_AC_KEYED")
    public static class Keyed {
        @EmbeddedId
        private Key id;
        @MapsId("owner")
        @ManyToOne
        @JoinColumn(name = "OWNER_ID")
        private Owner owner;
        private String other;

        public static Keyed create() {
            return new Keyed();
        }

        void other(String other) {
            this.other = other;
        }
    }

    public static class KeyedUseConstructor extends UseConstructor {
    }

    @Emf(name = "recordAccessors", createTables = DDLGen.DROP_CREATE, classes = {WovenLabeled.class, ComparedLabeled.class,
            Label.class, Owner.class, Keyed.class, Key.class})
    private EntityManagerFactory emf;

    @Before
    public void insert() {
        for (String table : new String[] {"REC_AC_LABELED", "REC_AC_COMPARED"}) {
            sql("delete from " + table);
            sql("insert into " + table + " (ID, NAME, OTHER) values (1, 't', 'o')");
        }
        sql("delete from REC_AC_KEYED");
        sql("delete from REC_AC_OWNER");
        sql("insert into REC_AC_OWNER (ID) values (7)");
        forget();
    }

    @Test
    public void testReadOutsideOfTransaction() {
        for (Class<? extends Labeled> type : types()) {
            for (int i = 0; i < 3; i++) {
                try (EntityManager em = emf.createEntityManager()) {
                    Labeled labeled = em.find(type, 1L);
                    assertEquals("t", labeled.label().stored());
                    assertEquals("t!", labeled.label().name());
                }
            }
        }
    }

    /** Neither a read nor a change of another attribute may write the record. */
    @Test
    public void testReadInTransaction() {
        for (Class<? extends Labeled> type : types()) {
            assertStored(type, em -> em.find(type, 1L));
            assertStored(type, em -> em.find(type, 1L));
            assertStored(type, em -> {
                Labeled labeled = em.find(type, 1L);
                em.refresh(labeled);
                return labeled;
            });
            assertStored(type, em -> {
                Labeled labeled = em.find(type, 1L);
                labeled.other("changed");
                return labeled;
            });
        }
    }

    @Test
    public void testChangeAndMerge() {
        for (Class<? extends Labeled> type : types()) {
            assertStored(type, em -> {
                Labeled labeled = em.find(type, 1L);
                labeled.label(new Label("t", null));
                return labeled;
            });
            Labeled detached;
            try (EntityManager em = emf.createEntityManager()) {
                detached = em.find(type, 1L);
            }
            detached.other("merged");
            assertStored(type, em -> em.merge(detached));
        }
    }

    @Test
    public void testEmbeddedId() {
        // The assertions are outside of the transactions, so that a failure doesn't leave locks for the other tests.
        Key key = new Key(7, "k");
        assertEquals(key, emf.callInTransaction(em -> {
            Keyed keyed = new Keyed();
            keyed.id = new Key(0, "k");
            keyed.owner = em.find(Owner.class, 7L);
            em.persist(keyed);
            em.flush();
            return keyed.id;
        }));
        for (int i = 0; i < 2; i++) {
            assertEquals(key, emf.callInTransaction(em -> {
                Keyed keyed = em.createQuery("select k from RecAccessorKeyed k", Keyed.class).getSingleResult();
                keyed.other("changed");
                return keyed.id;
            }));
            forget();
        }
        assertEquals("k", column("KIND", "REC_AC_KEYED"));
    }

    private static Iterable<Class<? extends Labeled>> types() {
        return List.of(WovenLabeled.class, ComparedLabeled.class);
    }

    private void assertStored(Class<? extends Labeled> type, Function<EntityManager, Labeled> action) {
        assertEquals(type.getSimpleName(), "t", emf.callInTransaction(em -> action.apply(em).label().stored()));
        assertEquals(type.getSimpleName(), "t", column("NAME", type == WovenLabeled.class ? "REC_AC_LABELED" : "REC_AC_COMPARED"));
    }

    private Object column(String column, String table) {
        return emf.callInTransaction(em -> em.createNativeQuery("select " + column + " from " + table).getSingleResult());
    }

    private void forget() {
        emf.unwrap(ServerSession.class).getIdentityMapAccessor().initializeAllIdentityMaps();
    }

    private void sql(String sql) {
        emf.unwrap(ServerSession.class).executeNonSelectingSQL(sql);
    }
}
