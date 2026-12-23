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

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * A record can't be filled in place. The row must replace a record that the entity already has,
 * whether its constructor set it or it was read earlier.
 */
@RunWith(EmfRunner.class)
public class TestRecordFromRow {

    @Embeddable
    public record RowMoney(long amount, String currency) {
    }

    @Embeddable
    public record RowDetails(String note, RowMoney fee, @ManyToOne RowPartner partner, RowExtra extra) {
    }

    @Embeddable
    public static class RowExtra {
        private String extra;

        public RowExtra() {
        }

        RowExtra(String extra) {
            this.extra = extra;
        }
    }

    @Entity(name = "RowPartner")
    @Table(name = "REC_ROW_PARTNER")
    public static class RowPartner {
        @Id
        private long id;
    }

    /**
     * The entities of this module are woven. A woven entity is created without its initial values and tracks its
     * changes, so this one is set up to behave like an entity that isn't woven.
     */
    @Entity(name = "RowAccount")
    @Customizer(UseConstructor.class)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @Table(name = "REC_ROW_ACCOUNT")
    public static class RowAccount {
        @Id
        private long id;
        @Version
        private long version;
        private String name;
        @Embedded
        private RowBalance balance = new RowBalance(0, "initial");
        @Embedded
        private RowDetails details = new RowDetails("initial", new RowMoney(0, "initial"), null, new RowExtra("initial"));

        public static RowAccount create() {
            return new RowAccount();
        }
    }

    public static class UseConstructor implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.getInstantiationPolicy().useMethodInstantiationPolicy("create");
        }
    }

    @Embeddable
    public record RowBalance(long balance, String unit) {
    }

    @Embeddable
    public record RowLink(String label, @ManyToOne RowPartner partner, RowExtra extra) {
    }

    /** The entity takes values from the cached one, but these components belong to the record. */
    @Entity(name = "RowGuarded")
    @Customizer(UseConstructor.class)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @Cache(isolation = CacheIsolationType.PROTECTED)
    @Table(name = "REC_ROW_GUARDED")
    public static class RowGuarded {
        @Id
        private long id;
        @Embedded
        private RowLink link = new RowLink("initial", null, new RowExtra("initial"));

        public static RowGuarded create() {
            return new RowGuarded();
        }
    }

    @Embeddable
    public record RowTagged(long cents, @Transient int marker) {
    }

    @Entity(name = "RowTicket")
    @Customizer(UseConstructor.class)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @Table(name = "REC_ROW_TICKET")
    public static class RowTicket {
        @Id
        private long id;
        @Embedded
        private RowTagged tagged = new RowTagged(0, 7);

        public static RowTicket create() {
            return new RowTicket();
        }
    }

    /** Without initial values there is no record that could provide what the row doesn't. */
    @Entity(name = "RowBare")
    @Table(name = "REC_ROW_BARE")
    public static class RowBare {
        @Id
        private long id;
        @Embedded
        private RowDetails details;
        @Embedded
        private RowTagged tagged;
    }

    private static final String TABLE = "REC_ROW_ACCOUNT";

    @Emf(name = "recordFromRow", createTables = DDLGen.DROP_CREATE, classes = {
            RowAccount.class, RowPartner.class, RowMoney.class, RowDetails.class, RowExtra.class, RowBalance.class,
            RowGuarded.class, RowLink.class, RowTicket.class, RowTagged.class, RowBare.class})
    private EntityManagerFactory emf;

    @Before
    public void insert() {
        emf.runInTransaction(em -> {
            for (String entity : new String[] {"RowAccount", "RowGuarded", "RowTicket", "RowBare"}) {
                em.createQuery("delete from " + entity).executeUpdate();
            }
            em.createQuery("delete from RowPartner").executeUpdate();
            for (long id = 1; id <= 2; id++) {
                RowPartner partner = new RowPartner();
                partner.id = id;
                em.persist(partner);
            }
        });
        emf.runInTransaction(em -> {
            RowAccount account = new RowAccount();
            account.id = 1;
            account.name = "a";
            account.balance = new RowBalance(950, "EUR");
            account.details = new RowDetails("note", new RowMoney(5, "USD"), em.find(RowPartner.class, 1L), new RowExtra("extra note"));
            em.persist(account);
        });
        forget();
    }

    @Test
    public void testInitialValueIsReplaced() {
        Map<String, Function<EntityManager, RowAccount>> reads = new LinkedHashMap<>();
        reads.put("find", em -> em.find(RowAccount.class, 1L));
        reads.put("query", TestRecordFromRow::query);
        reads.put("find after query", em -> {
            query(em);
            em.clear();
            return em.find(RowAccount.class, 1L);
        });
        reads.put("refresh", em -> {
            RowAccount account = em.find(RowAccount.class, 1L);
            em.refresh(account);
            return account;
        });
        reads.forEach((name, read) -> inAndOutsideOfTransaction(em -> {
            RowAccount account = read.apply(em);
            assertEquals(name, new RowBalance(950, "EUR"), account.balance);
            assertDetails(name, "note", 5, 1, account);
        }));
    }

    @Test
    public void testNullReplacesInitialValue() {
        sql("update " + TABLE + " set BALANCE = null, UNIT = null");
        inAndOutsideOfTransaction(em -> assertNull(em.find(RowAccount.class, 1L).balance));
    }

    @Test
    public void testUpdateStartsFromTheRow() {
        emf.runInTransaction(em -> {
            RowAccount account = em.find(RowAccount.class, 1L);
            account.balance = new RowBalance(account.balance.balance() + 100, account.balance.unit());
        });
        assertEquals(1050L, stored());
    }

    /** The change must not be missed because the new value equals the initial one. */
    @Test
    public void testUpdateToTheInitialValue() {
        emf.runInTransaction(em -> em.find(RowAccount.class, 1L).balance = new RowBalance(0, "initial"));
        assertEquals(0L, stored());
    }

    @Test
    public void testRefreshReadsChangedRow() {
        Map<String, Function<EntityManager, RowAccount>> reads = new LinkedHashMap<>();
        reads.put("refresh", em -> {
            RowAccount account = em.find(RowAccount.class, 1L);
            em.refresh(account);
            return account;
        });
        reads.put("query with refresh hint", em -> em.createQuery("select a from RowAccount a", RowAccount.class)
                .setHint(QueryHints.REFRESH, HintValues.TRUE).getSingleResult());
        reads.put("find after evictAll", em -> {
            emf.getCache().evictAll();
            return em.find(RowAccount.class, 1L);
        });
        reads.forEach((name, read) -> inAndOutsideOfTransaction(em -> {
            sql("update " + TABLE + " set BALANCE = 950, NOTE = 'note', AMOUNT = 5, PARTNER_ID = 1, EXTRA = 'extra note'");
            forget();
            emf.runInTransaction(other -> assertEquals(950, other.find(RowAccount.class, 1L).balance.balance()));
            sql("update " + TABLE + " set BALANCE = 7, NOTE = 'new', AMOUNT = 6, PARTNER_ID = 2, EXTRA = 'extra new'");
            RowAccount account = read.apply(em);
            assertEquals(name, new RowBalance(7, "EUR"), account.balance);
            assertDetails(name, "new", 6, 2, account);
        }));
    }

    @Test
    public void testRefreshDiscardsLocalChange() {
        emf.runInTransaction(em -> {
            RowAccount account = em.find(RowAccount.class, 1L);
            account.balance = new RowBalance(1, "USD");
            em.refresh(account);
            assertEquals(new RowBalance(950, "EUR"), account.balance);
        });
        assertEquals(950L, stored());
    }

    /** What the result set leaves out keeps the value it had. */
    @Test
    public void testRowWithoutSomeColumns() {
        try (EntityManager em = emf.createEntityManager()) {
            RowAccount account = (RowAccount) em.createNativeQuery(
                    "select ID, VERSION, NAME, BALANCE, NOTE from " + TABLE, RowAccount.class).getSingleResult();
            assertEquals(new RowBalance(950, "initial"), account.balance);
            assertEquals("note", account.details.note());
            assertEquals(new RowMoney(0, "initial"), account.details.fee());
            assertNull(account.details.partner());
            assertEquals("initial", account.details.extra().extra);
        }
    }

    @Test
    public void testNullNestedRecord() {
        emf.runInTransaction(em -> {
            RowBare bare = new RowBare();
            bare.id = 1;
            bare.details = new RowDetails("note", null, null, null);
            em.persist(bare);
        });
        sql("update " + TABLE + " set AMOUNT = null, CURRENCY = null");
        inAndOutsideOfTransaction(em -> {
            RowAccount account = em.find(RowAccount.class, 1L);
            RowBare bare = em.find(RowBare.class, 1L);
            for (int i = 0; i < 2; i++) {
                assertEquals("note", account.details.note());
                assertNull(account.details.fee());
                assertEquals("extra note", account.details.extra().extra);
                assertEquals("note", bare.details.note());
                assertNull(bare.details.fee());
                em.refresh(account);
                em.refresh(bare);
            }
        });
    }

    @Test
    public void testRefreshAfterNestedRecordWasRemoved() {
        inAndOutsideOfTransaction(em -> {
            sql("update " + TABLE + " set NOTE = 'note', AMOUNT = 5, CURRENCY = 'USD'");
            forget();
            RowAccount account = em.find(RowAccount.class, 1L);
            assertEquals(new RowMoney(5, "USD"), account.details.fee());
            sql("update " + TABLE + " set NOTE = 'removed', AMOUNT = null, CURRENCY = null");
            em.refresh(account);
            assertEquals("removed", account.details.note());
            assertNull(account.details.fee());
        });
    }

    @Test
    public void testRecordOfProtectedEntity() {
        emf.runInTransaction(em -> {
            RowGuarded guarded = new RowGuarded();
            guarded.id = 1;
            guarded.link = new RowLink("one", em.find(RowPartner.class, 1L), new RowExtra("one"));
            em.persist(guarded);
        });
        inAndOutsideOfTransaction(em -> {
            sql("update REC_ROW_GUARDED set LABEL = 'one', PARTNER_ID = 1, EXTRA = 'one'");
            forget();
            // The first find builds the cached entity, the second one starts from it.
            for (int i = 0; i < 2; i++) {
                RowGuarded guarded = em.find(RowGuarded.class, 1L);
                assertLink("one", 1, guarded, em);
                em.clear();
            }
            RowGuarded guarded = em.find(RowGuarded.class, 1L);
            sql("update REC_ROW_GUARDED set LABEL = 'two', PARTNER_ID = 2, EXTRA = 'two'");
            em.refresh(guarded);
            assertLink("two", 2, guarded, em);
            sql("update REC_ROW_GUARDED set LABEL = 'none', PARTNER_ID = null, EXTRA = null");
            em.refresh(guarded);
            assertEquals(new RowLink("none", null, null), guarded.link);
        });
    }

    /** The row has no value for a transient component. */
    @Test
    public void testTransientComponent() {
        emf.runInTransaction(em -> {
            RowTicket ticket = new RowTicket();
            ticket.id = 1;
            ticket.tagged = new RowTagged(5, 1);
            em.persist(ticket);
            RowBare bare = new RowBare();
            bare.id = 1;
            bare.tagged = new RowTagged(5, 1);
            em.persist(bare);
        });
        inAndOutsideOfTransaction(em -> {
            sql("update REC_ROW_TICKET set CENTS = 5");
            forget();
            RowTicket ticket = em.find(RowTicket.class, 1L);
            assertEquals(new RowTagged(5, 7), ticket.tagged);
            sql("update REC_ROW_TICKET set CENTS = 6");
            em.refresh(ticket);
            assertEquals(new RowTagged(6, 7), ticket.tagged);
            assertEquals(new RowTagged(5, 0), em.find(RowBare.class, 1L).tagged);
        });
    }

    private static void assertLink(String label, long partner, RowGuarded guarded, EntityManager em) {
        assertEquals(label, guarded.link.label());
        assertEquals(partner, guarded.link.partner().id);
        assertEquals(label, guarded.link.extra().extra);
        assertSame(em.find(RowPartner.class, partner), guarded.link.partner());
    }

    private void inAndOutsideOfTransaction(Consumer<EntityManager> test) {
        forget();
        try (EntityManager em = emf.createEntityManager()) {
            test.accept(em);
        }
        forget();
        emf.runInTransaction(test);
    }

    /** Not evictAll(): it keeps invalid entities and would hide the initial value. */
    private void forget() {
        emf.unwrap(ServerSession.class).getIdentityMapAccessor().initializeAllIdentityMaps();
    }

    private void sql(String sql) {
        emf.unwrap(ServerSession.class).executeNonSelectingSQL(sql);
    }

    private Object stored() {
        return emf.callInTransaction(em -> ((Number) em.createNativeQuery("select BALANCE from " + TABLE).getSingleResult()).longValue());
    }

    private static RowAccount query(EntityManager em) {
        return em.createQuery("select a from RowAccount a", RowAccount.class).getSingleResult();
    }

    private static void assertDetails(String message, String note, long fee, long partner, RowAccount account) {
        assertEquals(message, note, account.details.note());
        assertEquals(message, new RowMoney(fee, "USD"), account.details.fee());
        assertEquals(message, partner, account.details.partner().id);
        assertEquals(message, "extra " + note, account.details.extra().extra);
    }
}
