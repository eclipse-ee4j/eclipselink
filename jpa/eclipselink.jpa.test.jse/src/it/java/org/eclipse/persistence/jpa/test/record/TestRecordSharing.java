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
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.CopyPolicy;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.eclipse.persistence.sessions.changesets.AggregateChangeRecord;
import org.eclipse.persistence.sessions.changesets.ObjectChangeSet;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Each persistence context has its own copy of an embedded record. Only the backup of an entity has the same instance,
 * if nothing in the record can change.
 */
@RunWith(EmfRunner.class)
public class TestRecordSharing {

    public enum Currency { EUR, USD }

    @Embeddable
    public record Money(BigDecimal amount, @Enumerated(EnumType.STRING) Currency currency) {
    }

    @Embeddable
    public record Price(@Embedded Money money, LocalDate validFrom, int quantity, @Transient String note) {
    }

    @Embeddable
    public record WithArray(byte[] bytes) {
    }

    @Embeddable
    public record WithDate(Date createdOn) {
    }

    @Embeddable
    public static class Mutable {
        private String text;
    }

    @Embeddable
    public record WithClass(@Embedded Mutable mutable) {
    }

    @Embeddable
    public record WithCollection(@ElementCollection @CollectionTable(name = "REC_SHARE_NAMES") List<String> names) {
    }

    @Embeddable
    public record WithEntity(@ManyToOne SharingTarget target) {
    }

    /** One of the nested records can change, so the whole record is copied. */
    @Embeddable
    public record WithNested(@Embedded Tag tag, @Embedded WithNestedArray array) {
    }

    @Embeddable
    public record WithNestedArray(byte[] nestedBytes) {
    }

    @Embeddable
    public record Tag(String tag) {
    }

    /** The declared type is immutable, but the mapping says that the value can change. */
    @Embeddable
    public record WithNote(@org.eclipse.persistence.annotations.Mutable @Convert(converter = NotedConverter.class) BigDecimal noted) {
    }

    @Embeddable
    public record WithNestedNote(@Embedded WithNote inner) {
    }

    public static class Noted extends BigDecimal {
        private String note;

        public Noted(String value, String note) {
            super(value);
            this.note = note;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Noted noted && super.equals(noted) && note.equals(noted.note);
        }

        @Override
        public int hashCode() {
            return super.hashCode();
        }
    }

    @Converter
    public static class NotedConverter implements AttributeConverter<BigDecimal, String> {
        @Override
        public String convertToDatabaseColumn(BigDecimal value) {
            return value == null ? null : value + ";" + ((Noted) value).note;
        }

        @Override
        public BigDecimal convertToEntityAttribute(String value) {
            if (value == null) {
                return null;
            }
            String[] parts = value.split(";");
            return new Noted(parts[0], parts[1]);
        }
    }

    @Entity(name = "NotedEntity")
    @Table(name = "REC_SHARE_NOTED")
    public static class NotedEntity {
        @Id
        private long id;
        @Version
        private int version;
        @Embedded
        private WithNote direct;
        @Embedded
        @AttributeOverride(name = "inner.noted", column = @Column(name = "NESTED_NOTED"))
        private WithNestedNote nested;
    }

    @Embeddable
    @CopyPolicy(CustomCopyPolicy.class)
    public record WithCopyPolicy(String copied) {
    }

    public static class CustomCopyPolicy extends RecordCopyPolicy {
        private static final AtomicInteger COPIES = new AtomicInteger();

        @Override
        public Object buildClone(Object domainObject, Session session) {
            COPIES.incrementAndGet();
            return super.buildClone(domainObject, session);
        }
    }

    @Entity(name = "CopyPolicyEntity")
    @Table(name = "REC_SHARE_POLICY")
    public static class CopyPolicyEntity {
        @Id
        private long id;
        @Embedded
        private WithCopyPolicy value;
        /** Without it, a woven entity tracks its changes and has no backup. */
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_POLICY_TAGS")
        private List<Tag> tags = new ArrayList<>();
    }

    /** A class with an immutable record. The old value of an attribute of this type has the backup's record in it. */
    @Embeddable
    public static class FeeDetails {
        @Embedded
        private Money money;
        private String description;

        public FeeDetails() {
        }

        FeeDetails(Money money, String description) {
            this.money = money;
            this.description = description;
        }
    }

    @Entity(name = "DetailsEntity")
    @Table(name = "REC_SHARE_DETAILS")
    public static class DetailsEntity {
        @Id
        private long id;
        @Embedded
        private FeeDetails details;
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_DETAILS_LIST")
        private List<FeeDetails> list = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_LIST_FEES")
        private List<Money> fees = new ArrayList<>();
    }

    /** A record that a converter creates. It is no embeddable, so the backup never shares it. */
    public record Code(String text) {
    }

    @Converter
    public static class CodeConverter implements AttributeConverter<Code, String> {
        @Override
        public String convertToDatabaseColumn(Code code) {
            return code == null ? null : code.text();
        }

        @Override
        public Code convertToEntityAttribute(String text) {
            return text == null ? null : new Code(text);
        }
    }

    @Entity(name = "KeyParent")
    @Table(name = "REC_SHARE_KEY_PARENT")
    public static class KeyParent {
        @Id
        private long id;
        @OneToMany
        @JoinColumn(name = "PARENT_ID")
        @MapKey(name = "price")
        private Map<Price, KeyChild> children = new HashMap<>();
        @OneToMany
        @JoinColumn(name = "ISSUED_PARENT_ID")
        @MapKey(name = "issued")
        private Map<Tag, KeyChild> byIssued = new HashMap<>();
        @OneToMany
        @JoinColumn(name = "CODE_PARENT_ID")
        @MapKey(name = "code")
        private Map<Code, KeyChild> byCode = new HashMap<>();
        @OneToMany
        @JoinColumn(name = "POLICY_PARENT_ID")
        @MapKey(name = "custom")
        private Map<WithCopyPolicy, KeyChild> byCustom = new HashMap<>();
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_KEY_FEES")
        private List<Money> fees = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_KEY_PRICES")
        private List<Price> prices = new ArrayList<>();
    }

    @Entity(name = "KeyChild")
    @Table(name = "REC_SHARE_KEY_CHILD")
    public static class KeyChild {
        @Id
        private long id;
        @Embedded
        private Price price;
        /** The name starts like the name of a getter. */
        @Embedded
        private Tag issued;
        @Convert(converter = CodeConverter.class)
        private Code code;
        @Embedded
        private WithCopyPolicy custom;
        /** Without it, a woven entity tracks its changes and has no backup. */
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_KEY_CHILD_TAGS")
        private List<Tag> tags = new ArrayList<>();
    }

    @Entity(name = "SharingTarget")
    @Table(name = "REC_SHARE_TARGET")
    public static class SharingTarget {
        @Id
        private long id;
    }

    @Entity(name = "SharingEntity")
    @Table(name = "REC_SHARE")
    public static class SharingEntity {
        @Id
        private long id;
        @Version
        private int version;
        @Embedded
        private Price price;
        @Embedded
        @AttributeOverride(name = "amount", column = @Column(name = "FEE_AMOUNT"))
        @AttributeOverride(name = "currency", column = @Column(name = "FEE_CURRENCY"))
        private Money fee;
        @Embedded
        @AttributeOverride(name = "amount", column = @Column(name = "TAX_AMOUNT"))
        @AttributeOverride(name = "currency", column = @Column(name = "TAX_CURRENCY"))
        private Money tax;
        @Embedded
        private WithArray array;
        @Embedded
        private WithDate date;
        @Embedded
        private WithClass clazz;
        @Embedded
        private WithCollection collection;
        @Embedded
        private WithEntity entity;
        @Embedded
        private WithNested nested;
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_TAGS")
        @OrderColumn(name = "TAG_POS")
        private List<Tag> tags = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_FEES")
        private List<Money> fees = new ArrayList<>();
    }

    /** The getter returns a constant instead of null. */
    @Entity(name = "DefaultEntity")
    @Table(name = "REC_SHARE_DEFAULT")
    @Access(AccessType.FIELD)
    public static class DefaultEntity {
        @Id
        private long id;
        @Transient
        private Money fee;
        @ElementCollection
        @CollectionTable(name = "REC_SHARE_DEFAULT_FEES")
        private List<Money> fees = new ArrayList<>();

        @Embedded
        @Access(AccessType.PROPERTY)
        public Money getFee() {
            return fee == null ? ONE : fee;
        }

        public void setFee(Money fee) {
            this.fee = fee;
        }
    }

    private static final Money ONE = new Money(BigDecimal.ONE, Currency.EUR);
    private static final Money TWO = new Money(BigDecimal.valueOf(2), Currency.USD);

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {SharingEntity.class, SharingTarget.class, DefaultEntity.class, Money.class, Price.class, WithArray.class,
            WithDate.class, Mutable.class, WithClass.class, WithCollection.class, WithEntity.class, WithNested.class, WithNestedArray.class, Tag.class,
            WithNote.class, WithNestedNote.class, NotedConverter.class, NotedEntity.class, WithCopyPolicy.class, CopyPolicyEntity.class,
            FeeDetails.class, DetailsEntity.class, KeyParent.class, KeyChild.class, CodeConverter.class})
    private EntityManagerFactory emf;

    @Test
    public void testBackupHasTheSameImmutableRecord() {
        persist(1);
        try (EntityManager em = emf.createEntityManager()) {
            SharingEntity entity = em.find(SharingEntity.class, 1L);
            SharingEntity backup = (SharingEntity) em.unwrap(UnitOfWorkImpl.class).getBackupClone(entity);
            assertNotSame(entity, backup);
            assertNotNull(entity.price);
            assertSame(entity.price, backup.price);
            assertSame(entity.fee, backup.fee);
            assertNotSame(entity.array, backup.array);
            assertNotSame(entity.array.bytes(), backup.array.bytes());
            assertNotSame(entity.date, backup.date);
            assertNotSame(entity.clazz, backup.clazz);
            assertNotSame(entity.clazz.mutable(), backup.clazz.mutable());
            assertNotSame(entity.collection, backup.collection);
            assertNotSame(entity.entity, backup.entity);
            assertNotSame(entity.nested, backup.nested);
            assertNotSame(entity.nested.array().nestedBytes(), backup.nested.array().nestedBytes());
        }
    }

    @Test
    public void testRecordsAreCopiedForEachContext() {
        persist(2);
        emf.getCache().evictAll();
        assertCopied(2, entity -> entity.price);
        assertCopied(2, entity -> entity.price.money());
        assertCopied(2, entity -> entity.fee);
        assertCopied(2, entity -> entity.array);
        assertCopied(2, entity -> entity.array.bytes());
        assertCopied(2, entity -> entity.date);
        assertCopied(2, entity -> entity.clazz);
        assertCopied(2, entity -> entity.clazz.mutable());
        assertCopied(2, entity -> entity.collection);
        assertCopied(2, entity -> entity.entity);
        assertCopied(2, entity -> entity.nested);
        assertCopied(2, entity -> entity.nested.array().nestedBytes());
        SharingEntity found = find(2);
        assertEquals(new Price(TWO, LocalDate.of(2026, 12, 25), 3, null), found.price);
        assertEquals(ONE, found.fee);
    }

    /** A change in the record itself is only found if the backup has a copy. */
    @Test
    public void testChangeInRecordIsSaved() {
        persist(16);
        emf.runInTransaction(em -> em.find(SharingEntity.class, 16L).clazz.mutable().text = "changed");
        for (int i = 0; i < 2; i++) {
            assertEquals("changed", find(16).clazz.mutable().text);
            emf.getCache().evictAll();
        }
    }

    @Test
    public void testChangesInCopiedRecordsStayInTheContext() {
        persist(3);
        try (EntityManager em = emf.createEntityManager()) {
            SharingEntity entity = em.find(SharingEntity.class, 3L);
            entity.array.bytes()[0] = 9;
            entity.nested.array().nestedBytes()[0] = 9;
            entity.clazz.mutable().text = "changed";
        }
        SharingEntity entity = find(3);
        assertArrayEquals(new byte[] {1, 2}, entity.array.bytes());
        assertArrayEquals(new byte[] {3, 4}, entity.nested.array().nestedBytes());
        assertEquals("text", entity.clazz.mutable().text);
    }

    @Test
    public void testReplacedRecord() {
        persist(4);
        Price old = find(4).price;
        Price replacement = new Price(ONE, LocalDate.of(2027, 1, 1), 5, null);
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.find(SharingEntity.class, 4L).price = replacement;
            em.flush();
            em.getTransaction().rollback();
        }
        assertEquals(old, find(4).price);

        emf.runInTransaction(em -> em.find(SharingEntity.class, 4L).price = replacement);
        assertEquals(replacement, find(4).price);
        emf.getCache().evictAll();
        assertEquals(replacement, find(4).price);
    }

    @Test
    public void testRefresh() {
        persist(5);
        try (EntityManager em = emf.createEntityManager()) {
            SharingEntity entity = em.find(SharingEntity.class, 5L);
            emf.runInTransaction(other -> other.createNativeQuery("UPDATE REC_SHARE SET FEE_AMOUNT = 7 WHERE ID = 5").executeUpdate());
            em.refresh(entity);
            assertEquals(0, new BigDecimal(7).compareTo(entity.fee.amount()));
            assertEquals(Currency.EUR, entity.fee.currency());
            assertEquals(TWO, entity.price.money());
        }
    }

    /** The same instance in two attributes with different columns and in two entities. */
    @Test
    public void testOneInstanceInSeveralAttributes() {
        for (long id : new long[] {6, 7}) {
            persist(id);
            emf.runInTransaction(em -> {
                SharingEntity entity = em.find(SharingEntity.class, id);
                entity.fee = ONE;
                entity.tax = ONE;
            });
        }
        emf.runInTransaction(em -> {
            em.find(SharingEntity.class, 6L).tax = TWO;
            SharingEntity second = em.find(SharingEntity.class, 7L);
            second.fee = TWO;
            second.price = new Price(second.tax, null, 0, null);
        });
        for (int i = 0; i < 2; i++) {
            SharingEntity first = find(6);
            SharingEntity second = find(7);
            assertEquals(ONE, first.fee);
            assertEquals(TWO, first.tax);
            assertEquals(TWO, second.fee);
            assertEquals(ONE, second.tax);
            assertEquals(ONE, second.price.money());
            emf.getCache().evictAll();
        }
    }

    /** Elements are deleted one by one, and an instance that was already deleted is skipped. So two owners need two instances. */
    @Test
    public void testOneInstanceInSeveralElementCollections() {
        Tag tag = new Tag("same");
        for (long id : new long[] {8, 9}) {
            persist(id);
            emf.runInTransaction(em -> {
                SharingEntity entity = em.find(SharingEntity.class, id);
                entity.tags.add(tag);
                entity.fees.add(ONE);
                entity.fees.add(TWO);
            });
        }
        emf.runInTransaction(em -> {
            for (long id : new long[] {8, 9}) {
                SharingEntity entity = em.find(SharingEntity.class, id);
                entity.tags.remove(tag);
                entity.fees.remove(ONE);
            }
        });
        for (int i = 0; i < 2; i++) {
            for (long id : new long[] {8, 9}) {
                SharingEntity entity = find(id);
                assertEquals(List.of(), new ArrayList<>(entity.tags));
                assertEquals(List.of(TWO), new ArrayList<>(entity.fees));
            }
            emf.getCache().evictAll();
        }
    }

    /** The entities got one instance from the application, each one adds its own value to its collection. */
    @Test
    public void testEmbeddedRecordBecomesElement() {
        for (long id : new long[] {10, 11}) {
            persist(id);
        }
        emf.runInTransaction(em -> {
            for (long id : new long[] {10, 11}) {
                SharingEntity entity = em.find(SharingEntity.class, id);
                entity.tax = ONE;
                assertEquals(ONE, entity.fee);
            }
        });
        emf.runInTransaction(em -> {
            for (long id : new long[] {10, 11}) {
                SharingEntity entity = em.find(SharingEntity.class, id);
                entity.fees.add(entity.fee);
                entity.fees.add(entity.tax);
            }
        });
        assertFees(List.of(ONE, ONE), 10, 11);
    }

    /** The second transaction reads the instance that the first one moved from one entity to the other. */
    @Test
    public void testAssignedRecordBecomesElement() {
        persist(12);
        persist(13);
        emf.getCache().evictAll();
        emf.runInTransaction(em -> em.find(SharingEntity.class, 12L).tax = em.find(SharingEntity.class, 13L).fee);
        emf.runInTransaction(em -> {
            SharingEntity first = em.find(SharingEntity.class, 12L);
            SharingEntity second = em.find(SharingEntity.class, 13L);
            first.fees.add(first.tax);
            second.fees.add(second.fee);
        });
        assertFees(List.of(ONE), 12, 13);
    }

    @Test
    public void testMergedRecordBecomesElement() {
        persist(14);
        persist(15);
        SharingEntity[] detached = {find(14), find(15)};
        for (SharingEntity entity : detached) {
            entity.fee = TWO;
        }
        emf.runInTransaction(em -> {
            for (SharingEntity entity : detached) {
                SharingEntity managed = em.merge(entity);
                managed.fees.add(managed.fee);
            }
        });
        assertFees(List.of(TWO), 14, 15);
    }

    /** The application keeps a record from an earlier context, whose entity adds its own value at the same time. */
    @Test
    public void testRecordFromOtherContextBecomesElement() {
        persist(17);
        persist(18);
        Money kept = find(17).fee;
        emf.runInTransaction(em -> {
            SharingEntity first = em.find(SharingEntity.class, 17L);
            first.fees.add(first.fee);
            em.find(SharingEntity.class, 18L).fees.add(kept);
        });
        assertFees(List.of(ONE), 17, 18);
    }

    /** The old value in a change set is another instance than the one that the entity had. */
    @Test
    public void testOldValueBecomesElement() {
        persist(19);
        persist(20);
        persist(21);
        emf.runInTransaction(em -> {
            SharingEntity first = em.find(SharingEntity.class, 19L);
            SharingEntity second = em.find(SharingEntity.class, 20L);
            SharingEntity third = em.find(SharingEntity.class, 21L);
            Money firstFee = first.fee;
            Money secondFee = second.fee;
            first.fee = TWO;
            second.fee = null;
            Money firstOld = (Money) changeOf(em, first, "fee").getOldValue();
            Money secondOld = (Money) changeOf(em, second, "fee").getOldValue();
            assertEquals(ONE, firstOld);
            assertEquals(ONE, secondOld);
            first.fees.add(firstFee);
            first.fees.add(firstOld);
            second.fees.add(secondFee);
            third.fees.add(secondOld);
        });
        assertFees(List.of(ONE, ONE), 19);
        assertFees(List.of(ONE), 20, 21);
    }

    @Test
    public void testOldValueOfNestedRecordBecomesElement() {
        persist(22);
        persist(23);
        emf.runInTransaction(em -> {
            SharingEntity first = em.find(SharingEntity.class, 22L);
            SharingEntity second = em.find(SharingEntity.class, 23L);
            Price price = first.price;
            first.price = new Price(ONE, price.validFrom(), price.quantity(), null);
            AggregateChangeRecord change = changeOf(em, first, "price");
            assertEquals(price, change.getOldValue());
            Money old = (Money) change.getChangedObject().getChangesForAttributeNamed("money").getOldValue();
            assertEquals(TWO, old);
            first.fees.add(price.money());
            second.fees.add(old);
        });
        assertFees(List.of(TWO), 22, 23);
    }

    /** The application keeps the record of a class embeddable and reads the old value after a change next to it. */
    @Test
    public void testRecordInOldClassEmbeddableBecomesElement() {
        persistDetails(1, 2);
        emf.runInTransaction(em -> {
            DetailsEntity first = em.find(DetailsEntity.class, 1L);
            Money saved = first.details.money;
            first.details.description = "changed";
            FeeDetails old = (FeeDetails) changeOf(em, first, "details").getOldValue();
            assertEquals("text", old.description);
            assertEquals(ONE, old.money);
            first.fees.add(saved);
            em.find(DetailsEntity.class, 2L).fees.add(old.money);
        });
        assertDetailsFees(List.of(ONE), 1, 2);
    }

    @Test
    public void testRecordInOldElementBecomesElement() {
        persistDetails(3, 4);
        emf.runInTransaction(em -> {
            DetailsEntity first = em.find(DetailsEntity.class, 3L);
            Money saved = first.list.get(0).money;
            first.list.get(0).description = "changed";
            ObjectChangeSet changes = em.unwrap(UnitOfWork.class).getCurrentChanges().getObjectChangeSetForClone(first);
            List<?> old = (List<?>) changes.getChangesForAttributeNamed("list").getOldValue();
            Money oldMoney = ((FeeDetails) old.get(0)).money;
            assertEquals(TWO, oldMoney);
            first.fees.add(saved);
            em.find(DetailsEntity.class, 4L).fees.add(oldMoney);
        });
        assertDetailsFees(List.of(TWO), 3, 4);
    }

    private void persistDetails(long... ids) {
        emf.runInTransaction(em -> {
            for (long id : ids) {
                DetailsEntity entity = new DetailsEntity();
                entity.id = id;
                entity.details = new FeeDetails(ONE, "text");
                entity.list.add(new FeeDetails(TWO, "element"));
                em.persist(entity);
            }
        });
    }

    private void assertDetailsFees(List<Money> expected, long... ids) {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            for (long id : ids) {
                assertEquals(expected, new ArrayList<>(em.find(DetailsEntity.class, id).fees));
            }
        }
    }

    /** The old key of a map comes from the backup of the value. */
    @Test
    public void testOldMapKeyBecomesElement() {
        Price price = new Price(ONE, LocalDate.of(2026, 12, 25), 1, null);
        emf.runInTransaction(em -> {
            KeyChild child = new KeyChild();
            child.id = 1;
            child.price = price;
            em.persist(child);
            KeyParent parent = new KeyParent();
            parent.id = 1;
            parent.children.put(price, child);
            em.persist(parent);
        });
        emf.runInTransaction(em -> {
            KeyParent parent = em.find(KeyParent.class, 1L);
            KeyChild child = parent.children.remove(price);
            Price saved = child.price;
            child.price = new Price(TWO, null, 2, null);
            parent.children.put(child.price, child);
            Price oldKey = (Price) em.unwrap(UnitOfWork.class).getCurrentChanges().getObjectChangeSetForClone(child).getOldKey();
            assertEquals(price, oldKey);
            parent.prices.add(saved);
            parent.prices.add(oldKey);
            parent.fees.add(saved.money());
            parent.fees.add(oldKey.money());
        });
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            KeyParent parent = em.find(KeyParent.class, 1L);
            assertEquals(List.of(price, price), new ArrayList<>(parent.prices));
            assertEquals(List.of(ONE, ONE), new ArrayList<>(parent.fees));
            assertEquals(1, parent.children.size());
            assertEquals(TWO, parent.children.keySet().iterator().next().money());
        }
    }

    /** Only a key that the backup shares is copied. The merge into the shared cache removes the entry with the old key. */
    @Test
    public void testOldMapKeyIsCopiedOnlyIfShared() {
        assertOldKey(2, true, new Tag("a"), new Tag("b"), parent -> parent.byIssued, child -> child.issued, (child, key) -> child.issued = key);
        assertOldKey(3, false, new Code("a"), new Code("b"), parent -> parent.byCode, child -> child.code, (child, key) -> child.code = key);
        assertOldKey(4, false, new WithCopyPolicy("a"), new WithCopyPolicy("b"), parent -> parent.byCustom, child -> child.custom,
                (child, key) -> child.custom = key);
    }

    private <K> void assertOldKey(long id, boolean shared, K before, K after, Function<KeyParent, Map<K, KeyChild>> map,
            Function<KeyChild, K> getter, BiConsumer<KeyChild, K> setter) {
        emf.runInTransaction(em -> {
            KeyChild child = new KeyChild();
            child.id = id;
            setter.accept(child, before);
            em.persist(child);
            KeyParent parent = new KeyParent();
            parent.id = id;
            map.apply(parent).put(before, child);
            em.persist(parent);
        });
        emf.runInTransaction(em -> {
            Map<K, KeyChild> children = map.apply(em.find(KeyParent.class, id));
            KeyChild child = children.remove(before);
            K had = getter.apply(child);
            K backup = getter.apply((KeyChild) em.unwrap(UnitOfWorkImpl.class).getBackupClone(child));
            setter.accept(child, after);
            children.put(after, child);
            Object oldKey = em.unwrap(UnitOfWork.class).getCurrentChanges().getObjectChangeSetForClone(child).getOldKey();
            assertEquals(before, oldKey);
            if (shared) {
                assertNotSame(had, oldKey);
            } else {
                assertSame(backup, oldKey);
            }
        });
        for (int i = 0; i < 2; i++) {
            try (EntityManager em = emf.createEntityManager()) {
                assertEquals(Set.of(after), new HashSet<>(map.apply(em.find(KeyParent.class, id)).keySet()));
            }
            emf.getCache().evictAll();
        }
    }

    private static AggregateChangeRecord changeOf(EntityManager em, Object entity, String attribute) {
        ObjectChangeSet changes = em.unwrap(UnitOfWork.class).getCurrentChanges().getObjectChangeSetForClone(entity);
        return (AggregateChangeRecord) changes.getChangesForAttributeNamed(attribute);
    }

    @Test
    public void testChangeInMutableMappingIsSaved() {
        emf.runInTransaction(em -> {
            NotedEntity entity = new NotedEntity();
            entity.id = 1;
            entity.direct = new WithNote(new Noted("1", "a"));
            entity.nested = new WithNestedNote(new WithNote(new Noted("2", "b")));
            em.persist(entity);
        });
        emf.runInTransaction(em -> ((Noted) em.find(NotedEntity.class, 1L).direct.noted()).note = "c");
        assertNotes("c", "b", 2);
        emf.runInTransaction(em -> ((Noted) em.find(NotedEntity.class, 1L).nested.inner().noted()).note = "d");
        assertNotes("c", "d", 3);
    }

    private void assertNotes(String direct, String nested, int version) {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            NotedEntity entity = em.find(NotedEntity.class, 1L);
            assertEquals(direct, ((Noted) entity.direct.noted()).note);
            assertEquals(nested, ((Noted) entity.nested.inner().noted()).note);
            assertEquals(version, entity.version);
        }
    }

    /** A copy policy of the application decides itself how the backup is copied. */
    @Test
    public void testCustomCopyPolicyCopiesTheBackup() {
        emf.runInTransaction(em -> {
            CopyPolicyEntity entity = new CopyPolicyEntity();
            entity.id = 1;
            entity.value = new WithCopyPolicy("a");
            em.persist(entity);
        });
        try (EntityManager em = emf.createEntityManager()) {
            int copies = CustomCopyPolicy.COPIES.get();
            CopyPolicyEntity entity = em.find(CopyPolicyEntity.class, 1L);
            CopyPolicyEntity backup = (CopyPolicyEntity) em.unwrap(UnitOfWorkImpl.class).getBackupClone(entity);
            assertNotNull(entity.value);
            assertEquals(entity.value, backup.value);
            assertNotSame(entity.value, backup.value);
            assertTrue(CustomCopyPolicy.COPIES.get() > copies);
        }
    }

    @Test
    public void testDefaultOfGetterBecomesElement() {
        for (long id : new long[] {1, 2}) {
            emf.runInTransaction(em -> {
                DefaultEntity entity = new DefaultEntity();
                entity.id = id;
                em.persist(entity);
            });
        }
        emf.runInTransaction(em -> em.createNativeQuery("UPDATE REC_SHARE_DEFAULT SET AMOUNT = NULL, CURRENCY = NULL").executeUpdate());
        emf.getCache().evictAll();
        findDefault(1);
        findDefault(2);
        emf.runInTransaction(em -> {
            for (long id : new long[] {1, 2}) {
                DefaultEntity entity = em.find(DefaultEntity.class, id);
                entity.fees.add(entity.getFee());
            }
        });
        emf.getCache().evictAll();
        assertEquals(List.of(ONE), findDefault(1));
        assertEquals(List.of(ONE), findDefault(2));
    }

    private List<Money> findDefault(long id) {
        try (EntityManager em = emf.createEntityManager()) {
            return new ArrayList<>(em.find(DefaultEntity.class, id).fees);
        }
    }

    /** Changes are found by instance, so an entity with the same constant must not be taken for a changed one. */
    @Test
    public void testUninvolvedEntityIsNotUpdated() {
        // The order in which the entities are compared varies, so one round could pass by chance.
        for (long id = 100; id < 160; id += 3) {
            long source = id;
            for (long i = id; i < id + 3; i++) {
                persist(i);
            }
            emf.runInTransaction(em -> em.find(SharingEntity.class, source + 2).fee = TWO);
            int version = find(source + 1).version;
            emf.runInTransaction(em -> {
                SharingEntity changed = em.find(SharingEntity.class, source + 2);
                em.find(SharingEntity.class, source + 1);
                changed.fee = em.find(SharingEntity.class, source).fee;
            });
            assertEquals(version, find(source + 1).version);
            assertEquals(ONE, find(source + 2).fee);
        }
    }

    @Test
    public void testOwnerOfAssignedRecordIsNotUpdated() {
        // See above, one round could pass by chance.
        for (long id = 200; id < 240; id += 2) {
            long source = id;
            persist(id);
            persist(id + 1);
            emf.runInTransaction(em -> em.find(SharingEntity.class, source + 1).fee = TWO);
            SharingEntity earlier = find(source);
            emf.runInTransaction(em -> {
                em.find(SharingEntity.class, source);
                em.find(SharingEntity.class, source + 1).fee = earlier.fee;
            });
            assertEquals(earlier.version, find(source).version);
            assertEquals(ONE, find(source + 1).fee);
        }
    }

    private void assertFees(List<Money> expected, long... ids) {
        for (int i = 0; i < 2; i++) {
            for (long id : ids) {
                assertEquals(expected, new ArrayList<>(find(id).fees));
            }
            emf.getCache().evictAll();
        }
    }

    private void persist(long id) {
        emf.runInTransaction(em -> {
            SharingTarget target = new SharingTarget();
            target.id = id;
            em.persist(target);
            SharingEntity entity = new SharingEntity();
            entity.id = id;
            entity.price = new Price(TWO, LocalDate.of(2026, 12, 25), 3, null);
            entity.fee = ONE;
            entity.array = new WithArray(new byte[] {1, 2});
            entity.date = new WithDate(new Date(1_000_000L));
            Mutable mutable = new Mutable();
            mutable.text = "text";
            entity.clazz = new WithClass(mutable);
            entity.collection = new WithCollection(new ArrayList<>(List.of("a")));
            entity.entity = new WithEntity(target);
            entity.nested = new WithNested(new Tag("t"), new WithNestedArray(new byte[] {3, 4}));
            em.persist(entity);
        });
    }

    private SharingEntity find(long id) {
        try (EntityManager em = emf.createEntityManager()) {
            SharingEntity entity = em.find(SharingEntity.class, id);
            entity.tags.size();
            entity.fees.size();
            return entity;
        }
    }

    private void assertCopied(long id, Function<SharingEntity, Object> attribute) {
        find(id);
        Object first = attribute.apply(find(id));
        assertNotNull(first);
        assertNotSame(first, attribute.apply(find(id)));
    }
}
