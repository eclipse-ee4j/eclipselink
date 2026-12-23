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
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.exceptions.EclipseLinkException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/**
 * Records used by entities with property access. The accessor of a component is its getter, there is no setter.
 */
@RunWith(EmfRunner.class)
public class TestRecordPropertyAccess {

    @Emf(name = "record-property-access", createTables = DDLGen.DROP_CREATE,
            classes = { Order.class, Product.class, Seat.class, Mixed.class, Key.class, Line.class, Note.class, Codes.class, DefaultCodes.class,
                    Parcel.class, Label.class })
    private EntityManagerFactory emf;

    @Test
    public void embeddableAndEmbeddedId() {
        Product product = new Product();
        product.setId(1);
        Order order = new Order();
        order.setId(new Key(1, "a"));
        order.setLine(new Line(3, "first", product, List.of("x", "y"), new Note("n")));
        inTransaction(em -> {
            em.persist(product);
            em.persist(order);
        });

        Line line = read(em -> {
            Line found = em.find(Order.class, new Key(1, "a")).getLine();
            assertEquals(List.of("x", "y"), List.copyOf(found.tags()));
            assertEquals(1, found.product().getId());
            return found;
        });
        assertEquals(3, line.x());
        assertEquals("first", line.label());
        assertEquals(new Note("n"), line.note());
        assertEquals("first", read(em -> em.createNativeQuery("SELECT LINE_LABEL FROM RPA_ORDER WHERE CODE = 'a'").getSingleResult()));

        // A record is replaced, not changed.
        inTransaction(em -> {
            Order found = em.find(Order.class, new Key(1, "a"));
            found.setLine(new Line(4, "second", found.getLine().product(), List.of("z"), null));
        });
        assertEquals(Integer.valueOf(4), read(em -> em.createQuery(
                "SELECT o.line.x FROM RpaOrder o WHERE o.line.label = 'second' AND o.id.code = 'a'", Integer.class).getSingleResult()));
        assertEquals("second", read(em -> em.find(Order.class, new Key(1, "a")).getLine().label()));
    }

    @Test
    public void idClass() {
        Seat seat = new Seat();
        seat.setSeatRow(7);
        seat.setLetter("C");
        seat.setGuest("guest");
        inTransaction(em -> em.persist(seat));
        assertEquals("guest", read(em -> em.find(Seat.class, new SeatKey(7, "C")).getGuest()));
        assertEquals(new SeatKey(7, "C"), emf.getPersistenceUnitUtil().getIdentifier(seat));
    }

    @Test
    public void valueComesFromAccessorOrField() {
        Mixed mixed = new Mixed();
        mixed.id = 1;
        mixed.codes = new Codes("abc", "abc", "abc", "abc");
        inTransaction(em -> em.persist(mixed));
        Object[] row = (Object[]) read(em -> em.createNativeQuery("SELECT BYFIELD, BYACCESSOR, BYCOMPONENT FROM RPA_MIXED WHERE ID = 1").getSingleResult());
        assertEquals("abc", row[0]);
        assertEquals("ABC", row[1]);
        assertEquals("abc", row[2]);
        assertEquals("ABC", read(em -> em.find(Mixed.class, 1).codes.byAccessor()));
        assertEquals("abc", read(em -> em.find(Mixed.class, 1).codes.value()));
    }

    /**
     * Without an access type on the record the one of the entity applies to every component.
     */
    @Test
    public void accessOfComponentNeedsAccessOnRecord() {
        Mixed mixed = new Mixed();
        mixed.id = 2;
        mixed.defaultCodes = new DefaultCodes("abc", "abc", "abc");
        inTransaction(em -> em.persist(mixed));
        Object[] row = (Object[]) read(em -> em.createNativeQuery(
                "SELECT ONACCESSOR, ONCOMPONENT, COMPILERACCESSOR FROM RPA_MIXED WHERE ID = 2").getSingleResult());
        assertEquals("abc", row[0]);
        assertEquals("abc", row[1]);
        assertEquals("abc", row[2]);
    }

    /**
     * The compiler does not copy the annotations of a component to an accessor which is written by hand.
     */
    @Test
    public void annotationsOfComponentWithWrittenAccessor() {
        Parcel parcel = new Parcel();
        parcel.setId(1);
        parcel.setLabel(new Label("text", "both", "skipped"));
        inTransaction(em -> em.persist(parcel));
        Object[] row = (Object[]) read(em -> em.createNativeQuery("SELECT TEXT_COLUMN, ACCESSOR_COLUMN FROM RPA_PARCEL WHERE ID = 1").getSingleResult());
        assertEquals("text", row[0]);
        assertEquals("both", row[1]);
        assertNull(JpaHelper.getServerSession(emf).getDescriptor(Parcel.class).getMappingForAttributeName("label")
                .getReferenceDescriptor().getMappingForAttributeName("skipped"));
        assertEquals("text", read(em -> em.find(Parcel.class, 1)).getLabel().text());
    }

    @Test
    public void setFails() {
        DatabaseMapping mapping = JpaHelper.getServerSession(emf).getDescriptor(Order.class).getMappingForAttributeName("line")
                .getReferenceDescriptor().getMappingForAttributeName("x");
        Line line = new Line(1, "l", null, List.of(), null);
        assertEquals(1, mapping.getAttributeValueFromObject(line));
        DescriptorException exception = assertThrows(DescriptorException.class, () -> mapping.setAttributeValueInObject(line, 2));
        assertEquals(DescriptorException.CANNOT_SET_RECORD_COMPONENT, exception.getErrorCode());
    }

    @Test
    public void idClassIsValidated() {
        assertDeploymentFails(ValidationException.INVALID_COMPOSITE_PK_ATTRIBUTE, "wrong-type");
        assertDeploymentFails(ValidationException.INVALID_COMPOSITE_PK_SPECIFICATION, "wrong-name");
    }

    @Test
    public void sharedWithDifferentAccessTypes() {
        assertDeploymentFails(ValidationException.CONFLICTNG_ACCESS_TYPE_FOR_EMBEDDABLE, "shared");
    }

    private void assertDeploymentFails(int errorCode, String mapping) {
        PersistenceConfiguration configuration = new PersistenceConfiguration("record-property-access-" + mapping);
        configuration.mappingFile("META-INF/record-property-access/" + mapping + "-orm.xml");
        emf.getProperties().forEach((name, value) -> {
            if (name.startsWith("jakarta.persistence.jdbc.")) {
                configuration.property(name, value);
            }
        });
        Throwable cause = assertThrows(Exception.class, () -> {
            try (EntityManagerFactory failing = configuration.createEntityManagerFactory()) {
                failing.createEntityManager().close();
            }
        });
        while (cause.getCause() != null && !(cause instanceof ValidationException)) {
            cause = cause.getCause();
        }
        assertEquals(cause.toString(), errorCode, ((EclipseLinkException) cause).getErrorCode());
    }

    private void inTransaction(Consumer<EntityManager> work) {
        emf.runInTransaction(work);
        emf.getCache().evictAll();
    }

    private <T> T read(Function<EntityManager, T> work) {
        emf.getCache().evictAll();
        T result = emf.callInTransaction(work);
        assertNotNull(result);
        return result;
    }

    @Embeddable
    public record Key(int number, String code) {
    }

    @Embeddable
    public record Note(String text) {
    }

    /** Has methods named like the accessors, and one component with a name of one letter. */
    @Embeddable
    public record Line(@Column(name = "X_VALUE") int x, @Column(name = "LINE_LABEL") String label,
            @ManyToOne(fetch = FetchType.LAZY) Product product, @ElementCollection List<String> tags, @Embedded Note note) {
        public Line x(int newX) {
            return new Line(newX, label, product, tags, note);
        }

        public String getDescription() {
            return x + label;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public record Codes(String byField, String byAccessor, @Access(AccessType.FIELD) String byComponent,
            @Access(AccessType.PROPERTY) String value) implements HasValue<String> {
        @Override
        public String byField() {
            return byField.toUpperCase();
        }

        @Override
        @Access(AccessType.PROPERTY)
        public String byAccessor() {
            return byAccessor.toUpperCase();
        }
    }

    @Embeddable
    public record DefaultCodes(String onAccessor, @Access(AccessType.PROPERTY) String onComponent, @Access(AccessType.PROPERTY) String compilerAccessor) {
        @Override
        @Access(AccessType.PROPERTY)
        public String onAccessor() {
            return onAccessor.toUpperCase();
        }

        @Override
        public String onComponent() {
            return onComponent.toUpperCase();
        }
    }

    /** The compiler adds a bridge method, {@code Object value()}, to the records which implement this interface. */
    public interface HasValue<T> {
        T value();
    }

    public interface HasLetter<T> {
        T letter();
    }

    @Embeddable
    public record Label(@Column(name = "TEXT_COLUMN") String text, @Column(name = "COMPONENT_COLUMN") String both, @Transient String skipped) {
        @Override
        public String text() {
            return text;
        }

        @Override
        @Column(name = "ACCESSOR_COLUMN")
        public String both() {
            return both;
        }

        @Override
        public String skipped() {
            return skipped;
        }
    }

    public record SeatKey(int seatRow, String letter) implements HasLetter<String> {
        public String letter(String other) {
            return other;
        }
    }

    public record WrongTypeKey(int a, Integer b) {
    }

    public record WrongNameKey(int a, String c) {
    }

    @Entity(name = "RpaOrder")
    @Table(name = "RPA_ORDER")
    public static class Order {
        private Key id;
        private Line line;

        @EmbeddedId
        public Key getId() {
            return id;
        }

        public void setId(Key id) {
            this.id = id;
        }

        @Embedded
        public Line getLine() {
            return line;
        }

        public void setLine(Line line) {
            this.line = line;
        }
    }

    @Entity(name = "RpaProduct")
    public static class Product {
        private int id;

        @Id
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }

    @Entity(name = "RpaSeat")
    @IdClass(SeatKey.class)
    public static class Seat {
        private int seatRow;
        private String letter;
        private String guest;

        @Id
        public int getSeatRow() {
            return seatRow;
        }

        public void setSeatRow(int seatRow) {
            this.seatRow = seatRow;
        }

        @Id
        public String getLetter() {
            return letter;
        }

        public void setLetter(String letter) {
            this.letter = letter;
        }

        public String getGuest() {
            return guest;
        }

        public void setGuest(String guest) {
            this.guest = guest;
        }
    }

    @Entity(name = "RpaParcel")
    @Table(name = "RPA_PARCEL")
    public static class Parcel {
        private int id;
        private Label label;

        @Id
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        @Embedded
        public Label getLabel() {
            return label;
        }

        public void setLabel(Label label) {
            this.label = label;
        }
    }

    @Entity(name = "RpaMixed")
    @Table(name = "RPA_MIXED")
    public static class Mixed {
        @Id
        int id;
        @Embedded
        Codes codes;
        @Embedded
        DefaultCodes defaultCodes;
    }

    // The build weaves every annotated class of this module, so the invalid models are mapped only in XML.

    public record PlainNote(String text) {
    }

    public static class TwoIds {
        private int a;
        private String b;

        public int getA() {
            return a;
        }

        public void setA(int a) {
            this.a = a;
        }

        public String getB() {
            return b;
        }

        public void setB(String b) {
            this.b = b;
        }
    }

    public static class WithNote {
        private int id;
        private PlainNote note;

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public PlainNote getNote() {
            return note;
        }

        public void setNote(PlainNote note) {
            this.note = note;
        }
    }

    public static class WithNoteField {
        int id;
        PlainNote note;
    }
}
