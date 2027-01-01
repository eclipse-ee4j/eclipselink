/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.RollbackException;
import jakarta.persistence.Table;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;
import org.eclipse.persistence.descriptors.changetracking.DeferredChangeDetectionPolicy;
import org.eclipse.persistence.descriptors.changetracking.ObjectChangeTrackingPolicy;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkChangeSet;
import org.eclipse.persistence.internal.weaving.PersistenceWeaved;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.mappings.foundation.AbstractDirectMapping;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.coordination.Command;
import org.eclipse.persistence.sessions.coordination.CommandManager;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assume.assumeTrue;

/**
 * Changes of collections in an embeddable have to be saved if a woven entity tracks its changes.
 */
@RunWith(EmfRunner.class)
public class TestEmbeddableCollectionChanges {

    @Entity(name = "EmbColItem")
    @Access(AccessType.FIELD)
    public static class Item {
        @Id
        private String id;

        public Item() {
        }

        Item(String id) {
            this.id = id;
        }

        @Override
        public String toString() {
            return id;
        }
    }

    /** Changes are only tracked in methods of the entity and of the embeddable. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Inner {
        private String text = "text";
        @ElementCollection
        private List<String> list = new ArrayList<>();
        @ElementCollection
        @OrderColumn
        private List<String> ordered = new ArrayList<>();
        @ElementCollection
        private Set<String> distinctValues = new HashSet<>();
        @ElementCollection
        private Map<String, String> map = new HashMap<>();
        @OneToMany(cascade = CascadeType.ALL)
        private List<Item> items = new ArrayList<>();

        static Inner of(String... values) {
            Inner inner = new Inner();
            for (String value : values) {
                inner.add(value);
            }
            return inner;
        }

        /** A new embeddable with the collections of another one. */
        static Inner sharing(Inner other) {
            Inner inner = new Inner();
            inner.list = other.list;
            inner.ordered = other.ordered;
            inner.distinctValues = other.distinctValues;
            inner.map = other.map;
            inner.items = other.items;
            return inner;
        }

        void add(String value) {
            ordered.add(value);
            addUnordered(value);
        }

        void addUnordered(String value) {
            addUnordered(value, new Item(value));
        }

        /** Adds an item that exists, or a new one if it is null. */
        void addValue(String value, Item item) {
            ordered.add(value);
            addUnordered(value, item == null ? new Item(value) : item);
        }

        private void addUnordered(String value, Item item) {
            list.add(value);
            distinctValues.add(value);
            map.put(value, value);
            items.add(item);
        }

        void remove(String value) {
            ordered.remove(value);
            removeUnordered(value);
        }

        void removeUnordered(String value) {
            list.remove(value);
            distinctValues.remove(value);
            map.remove(value);
            items.removeIf(item -> item.id.equals(value));
        }

        void insertAndRemove(String value) {
            ordered.add(0, value);
            ordered.remove(value);
        }

        void clear() {
            list.clear();
            ordered.clear();
            distinctValues.clear();
            map.clear();
            items.clear();
        }

        void replace(String... values) {
            Inner other = of(values);
            list = other.list;
            ordered = other.ordered;
            distinctValues = other.distinctValues;
            map = other.map;
            items = other.items;
        }

        void setToNull() {
            list = null;
            ordered = null;
            distinctValues = null;
            map = null;
            items = null;
        }

        void setText(String value) {
            text = value;
        }

        @Override
        public String toString() {
            return text + " " + new TreeSet<>(list) + new ArrayList<>(ordered) + new TreeSet<>(distinctValues) + new TreeMap<>(map) + new TreeSet<>(items.stream().map(Item::toString).toList());
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Outer {
        @Embedded
        private Inner inner = new Inner();

        void setInner(Inner value) {
            inner = value;
        }
    }

    public interface Owner {
        Inner getInner();

        void setInner(Inner inner);
    }

    /** The provider calls the setter for a new embeddable, too. */
    @Embeddable
    @Access(AccessType.PROPERTY)
    public static class Group {
        private List<Item> items = new ArrayList<>();
        private String label = "label";

        static Group of(String... ids) {
            Group group = new Group();
            for (String id : ids) {
                group.add(id);
            }
            return group;
        }

        @OneToMany(cascade = CascadeType.ALL)
        public List<Item> getItems() {
            return items;
        }

        public void setItems(List<Item> value) {
            items = value;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String value) {
            label = value;
        }

        void add(String id) {
            getItems().add(new Item(id));
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class GroupHolder {
        @Embedded
        @AssociationOverride(name = "items", joinTable = @JoinTable(name = "EMBCOL_NESTED"))
        @AttributeOverride(name = "label", column = @Column(name = "NESTED_LABEL"))
        private Group group = new Group();

        Group getGroup() {
            return group;
        }

        void setGroup(Group value) {
            group = value;
        }
    }

    /** Three embeddables of the same type, one of them in another embeddable. */
    @Entity(name = "EmbColPair")
    @Access(AccessType.FIELD)
    public static class Pair {
        @Id
        private long id = 1;
        @Embedded
        @AssociationOverride(name = "items", joinTable = @JoinTable(name = "EMBCOL_FIRST"))
        @AttributeOverride(name = "label", column = @Column(name = "FIRST_LABEL"))
        private Group first = new Group();
        @Embedded
        @AssociationOverride(name = "items", joinTable = @JoinTable(name = "EMBCOL_SECOND"))
        @AttributeOverride(name = "label", column = @Column(name = "SECOND_LABEL"))
        private Group second = new Group();
        @Embedded
        private GroupHolder holder = new GroupHolder();

        Group getFirst() {
            return first;
        }

        void setFirst(Group value) {
            first = value;
        }

        void swap() {
            Group previous = first;
            first = second;
            second = previous;
        }

        void swapWithNested() {
            Group previous = first;
            first = holder.getGroup();
            holder.setGroup(previous);
        }

        /** Sets the nested embeddable first. */
        void swapBackWithNested() {
            Group previous = holder.getGroup();
            holder.setGroup(first);
            first = previous;
        }

        @Override
        public String toString() {
            return toString(first) + " " + toString(second) + " " + toString(holder.getGroup());
        }

        private static String toString(Group group) {
            return new TreeSet<>(group.getItems().stream().map(Item::toString).toList()).toString();
        }
    }

    @Entity(name = "EmbColDirect")
    @Access(AccessType.FIELD)
    public static class Direct implements Owner {
        @Id
        private long id;
        @Embedded
        private Inner inner = new Inner();
        @ElementCollection
        private Map<String, String> own = new HashMap<>();
        @ElementCollection
        private List<String> tags = new ArrayList<>();

        public Direct() {
            this(1);
        }

        Direct(long id) {
            this.id = id;
        }

        @Override
        public Inner getInner() {
            return inner;
        }

        @Override
        public void setInner(Inner value) {
            inner = value;
        }

        void setOwn(Map<String, String> value) {
            own = value;
        }

        int ownSize() {
            return own.size();
        }

        List<String> getTags() {
            return tags;
        }

        void setTags(List<String> value) {
            tags = value;
        }
    }

    /** A record can't track its changes. */
    @Embeddable
    public record Codes(String code, @ElementCollection List<String> codeValues, @Embedded MoreCodes more) {
        static Codes of(String... values) {
            return new Codes(values[0], new ArrayList<>(List.of(values)), new MoreCodes(values[0], new ArrayList<>(List.of(values))));
        }
    }

    @Embeddable
    public record MoreCodes(String moreCode, @ElementCollection List<String> moreValues) {
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class CodesHolder {
        @Embedded
        private Codes codes;

        static CodesHolder of(String... values) {
            CodesHolder holder = new CodesHolder();
            holder.codes = Codes.of(values);
            return holder;
        }

        void setCodes(Codes value) {
            codes = value;
        }

        @Override
        public String toString() {
            return codes.code() + new TreeSet<>(codes.codeValues()) + codes.more().moreCode() + new TreeSet<>(codes.more().moreValues());
        }
    }

    @Embeddable
    public record Amount(String amount) {
    }

    /** The setter does not accept null. */
    @Embeddable
    @Access(AccessType.PROPERTY)
    public static class Price {
        private Amount amount;

        static Price of(Amount amount) {
            Price price = new Price();
            price.amount = amount;
            return price;
        }

        @Embedded
        public Amount getAmount() {
            return amount;
        }

        public void setAmount(Amount value) {
            amount = Objects.requireNonNull(value);
        }
    }

    /** A new object has an amount. */
    @Embeddable
    @Access(AccessType.PROPERTY)
    public static class Fee {
        private String currency = "USD";
        private Amount amount = new Amount("10");

        static Fee withoutAmount() {
            Fee fee = new Fee();
            fee.amount = null;
            return fee;
        }

        public String getCurrency() {
            return currency;
        }

        public void setCurrency(String value) {
            currency = value;
        }

        @Embedded
        @AttributeOverride(name = "amount", column = @Column(name = "FEE_AMOUNT"))
        public Amount getAmount() {
            return amount;
        }

        public void setAmount(Amount value) {
            amount = value;
        }
    }

    @Entity(name = "EmbColCoded")
    @Access(AccessType.FIELD)
    public static class Coded {
        @Id
        private long id;
        @Embedded
        private CodesHolder holder = CodesHolder.of("a", "b");
        @Embedded
        private Price price;
        @Embedded
        private Fee fee;

        public Coded() {
            this(1);
        }

        Coded(long id) {
            this.id = id;
        }

        CodesHolder getHolder() {
            return holder;
        }

        void setHolder(CodesHolder value) {
            holder = value;
        }

        Price getPrice() {
            return price;
        }

        void setPrice(Price value) {
            price = value;
        }

        void setFee(Fee value) {
            fee = value;
        }
    }

    @Entity(name = "EmbColNested")
    @Access(AccessType.FIELD)
    public static class Nested implements Owner {
        @Id
        private long id;
        @Embedded
        private Outer outer = new Outer();

        public Nested() {
            this(1);
        }

        Nested(long id) {
            this.id = id;
        }

        @Override
        public Inner getInner() {
            return outer.inner;
        }

        /** Replaces only the nested embeddable. */
        void setNestedInner(Inner value) {
            outer.setInner(value);
        }

        Outer getOuter() {
            return outer;
        }

        void setOuter(Outer value) {
            outer = value;
        }

        /** Replaces both embeddables. */
        @Override
        public void setInner(Inner value) {
            Outer replacement = new Outer();
            replacement.inner = value;
            outer = replacement;
        }
    }

    /** The same as {@code @ChangeTracking(ChangeTrackingType.OBJECT)}, but that fails without weaving. */
    public static class ObjectTrackingCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            if (ChangeTracker.class.isAssignableFrom(descriptor.getJavaClass())) {
                descriptor.setObjectChangePolicy(new ObjectChangeTrackingPolicy());
            }
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @Customizer(ObjectTrackingCustomizer.class)
    public static class ObjectTracked {
        private String text = "text";

        void setText(String value) {
            text = value;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class NotTracked {
        @ElementCollection
        private List<String> untrackedValues = new ArrayList<>();
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class MixedHolder {
        @Embedded
        private ObjectTracked value = new ObjectTracked();
        @Embedded
        private NotTracked notTracked = new NotTracked();
        @Embedded
        private Fee fee;

        void setFee(Fee newFee) {
            fee = newFee;
        }

        void setNotTracked(String... values) {
            NotTracked replacement = new NotTracked();
            replacement.untrackedValues.addAll(List.of(values));
            notTracked = replacement;
        }
    }

    /** Only the entity and the outer embeddable track each attribute. */
    @Entity(name = "EmbColMixed")
    @Access(AccessType.FIELD)
    public static class Mixed {
        @Id
        private long id = 1;
        @Embedded
        private MixedHolder holder = new MixedHolder();

        void setHolder(MixedHolder value) {
            holder = value;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Shape {
        @ManyToMany
        @JoinTable(name = "EMBCOL_CORNER")
        private List<Item> corners = new ArrayList<>();

        static Shape of(EntityManager em, Shape shape, String... ids) {
            for (String id : ids) {
                shape.corners.add(em.find(Item.class, id));
            }
            return shape;
        }

        List<Item> getCorners() {
            return corners;
        }

        Set<String> getIds() {
            return new TreeSet<>(corners.stream().map(Item::toString).toList());
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class NamedShape extends Shape {
        private String name = "name";
        @Embedded
        private Details details = new Details();
    }

    /** Only a subclass of the shape has it. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Details {
        private String label = "label";

        void setLabel(String value) {
            label = value;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class ColoredShape extends Shape {
        private String color = "red";
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class ShapeBox {
        @Embedded
        private Shape shape = new NamedShape();
    }

    @Entity(name = "EmbColBox")
    @Access(AccessType.FIELD)
    public static class BoxOwner {
        @Id
        private long id = 1;
        @Embedded
        private ShapeBox box = new ShapeBox();
    }

    @Entity(name = "EmbColShape")
    @Access(AccessType.FIELD)
    public static class ShapeOwner {
        @Id
        private long id = 1;
        @Embedded
        private Shape shape;

        Shape getShape() {
            return shape;
        }

        void setShape(Shape value) {
            shape = value;
        }
    }

    /** There is no annotation for embeddables with subclasses. */
    public static class ShapeCustomizer implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            ClassDescriptor parent = session.getDescriptor(Shape.class);
            parent.descriptorIsAggregate();
            parent.getInheritancePolicy().setClassIndicatorFieldName("KIND");
            for (Class<?> type : List.of(Shape.class, NamedShape.class, ColoredShape.class)) {
                parent.getInheritancePolicy().addClassIndicator(type, type.getSimpleName());
                if (type != Shape.class) {
                    ClassDescriptor child = session.getDescriptor(type);
                    child.getInheritancePolicy().setParentClass(Shape.class);
                    child.removeMappingForAttributeName("corners");
                }
            }
        }
    }

    /** The embeddables only know that something has changed. */
    public static class ObjectTrackedShapeCustomizer extends ShapeCustomizer {
        @Override
        public void customize(Session session) {
            super.customize(session);
            for (Class<?> type : List.of(Shape.class, NamedShape.class, ColoredShape.class)) {
                new ObjectTrackingCustomizer().customize(session.getDescriptor(type));
            }
            new ObjectTrackingCustomizer().customize(session.getDescriptor(ShapeBox.class));
            new ObjectTrackingCustomizer().customize(session.getDescriptor(Details.class));
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Tagged {
        private String label = "label";
        @ElementCollection
        private List<String> tags = new ArrayList<>();

        static Tagged of(Tagged tagged, String... values) {
            tagged.tags.addAll(List.of(values));
            return tagged;
        }

        void addTag(String value) {
            tags.add(value);
        }
    }

    /** It has a collection that the superclass does not have. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class MarkedTagged extends Tagged {
        @ManyToMany
        @JoinTable(name = "EMBCOL_MARK", joinColumns = @JoinColumn(name = "OWNER_ID", referencedColumnName = "ID"),
                inverseJoinColumns = @JoinColumn(name = "ITEM_ID", referencedColumnName = "ID"))
        private List<Item> marks = new ArrayList<>();
    }

    /** It is not woven, but its superclass is. */
    @Embeddable
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class UntrackedTagged extends Tagged {
        private String untracked = "untracked";
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class TaggedBox {
        @Embedded
        private Tagged tagged = new Tagged();

        static TaggedBox of(Tagged tagged) {
            TaggedBox box = new TaggedBox();
            box.tagged = tagged;
            return box;
        }

        void setTagged(Tagged value) {
            tagged = value;
        }
    }

    @Entity(name = "EmbColTagged")
    @Access(AccessType.FIELD)
    public static class TaggedOwner {
        @Id
        private long id = 1;
        @Embedded
        private TaggedBox box;

        static TaggedOwner of(Tagged tagged) {
            TaggedOwner owner = new TaggedOwner();
            owner.box = TaggedBox.of(tagged);
            return owner;
        }

        void setBox(TaggedBox value) {
            box = value;
        }
    }

    /** Creates the join table, that is not done for a subclass of an embeddable. */
    @Entity(name = "EmbColMark")
    @Table(name = "EMBCOL_MARK")
    @Access(AccessType.FIELD)
    public static class Mark {
        @Id
        @Column(name = "OWNER_ID")
        private long ownerId;
        @Column(name = "ITEM_ID")
        private String itemId;
    }

    /** The join columns need an entity that has the subclass itself. */
    @Entity(name = "EmbColMarked")
    @Access(AccessType.FIELD)
    public static class MarkedOwner {
        @Id
        private long id;
        @Embedded
        private MarkedTagged tagged;
    }

    public static class TaggedCustomizer implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            ClassDescriptor parent = session.getDescriptor(Tagged.class);
            parent.descriptorIsAggregate();
            parent.getInheritancePolicy().setClassIndicatorFieldName("KIND");
            for (Class<?> type : List.of(Tagged.class, MarkedTagged.class, UntrackedTagged.class)) {
                parent.getInheritancePolicy().addClassIndicator(type, type.getSimpleName());
                if (type != Tagged.class) {
                    ClassDescriptor child = session.getDescriptor(type);
                    child.getInheritancePolicy().setParentClass(Tagged.class);
                    child.removeMappingForAttributeName("label");
                    child.removeMappingForAttributeName("tags");
                }
            }
            session.getDescriptor(MarkedOwner.class).removeMappingForAttributeName("tagged");
        }
    }

    public static class DeferredTaggedCustomizer extends TaggedCustomizer {
        @Override
        public void customize(Session session) {
            super.customize(session);
            for (Class<?> type : List.of(Tagged.class, TaggedBox.class)) {
                session.getDescriptor(type).setObjectChangePolicy(new DeferredChangeDetectionPolicy());
            }
        }
    }

    /** With the customizer, the date can change without an event, so this embeddable cannot track its changes. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Dated {
        private String label = "label";
        @Temporal(TemporalType.TIMESTAMP)
        private Date date = new Date(0);

        void setLabel(String value) {
            label = value;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    public static class DatedBox {
        @Embedded
        private Dated dated = new Dated();
    }

    /** The classes are woven before this is known. */
    public static class DatedCustomizer implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            ((AbstractDirectMapping) session.getDescriptor(Dated.class).getMappingForAttributeName("date")).setIsMutable(true);
        }
    }

    @Entity(name = "EmbColDated")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    public static class DatedOwner {
        @Id
        private long id = 1;
        @Embedded
        private DatedBox box = new DatedBox();
    }

    /** The key of the map is not an attribute of the item. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Keyed {
        @ManyToMany
        @MapKeyColumn(name = "ITEM_KEY")
        private Map<String, Item> keyed = new HashMap<>();
    }

    @Entity(name = "EmbColKeyed")
    @Access(AccessType.FIELD)
    public static class KeyedOwner {
        @Id
        private long id = 1;
        @Embedded
        private Keyed keyed = new Keyed();

        void replaceKeyed() {
            Keyed copy = new Keyed();
            copy.keyed = new HashMap<>(keyed.keyed);
            keyed = copy;
        }

        void clearKeyed() {
            keyed = new Keyed();
        }
    }

    /** The entity only knows that something has changed. */
    @Entity(name = "EmbColObject")
    @Access(AccessType.FIELD)
    @Customizer(ObjectTrackingCustomizer.class)
    public static class ObjectOwner implements Owner {
        @Id
        private long id = 1;
        @Embedded
        private Outer outer = new Outer();

        @Override
        public Inner getInner() {
            return outer.inner;
        }

        @Override
        public void setInner(Inner value) {
            Outer replacement = new Outer();
            replacement.inner = value;
            outer = replacement;
        }
    }

    public static class DeferredCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.setObjectChangePolicy(new DeferredChangeDetectionPolicy());
        }
    }

    /** Woven, so it reports to its listener, but the descriptor compares. */
    @Embeddable
    @Access(AccessType.FIELD)
    @Customizer(DeferredCustomizer.class)
    public static class DeferredText {
        @ElementCollection
        private List<String> storedValues = new ArrayList<>(List.of("saved"));
        private String deferredText = "old";

        void setStoredValues(List<String> values) {
            storedValues = values;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Wrapper {
        private String stamp = "v1";
        @Embedded
        private DeferredText content = new DeferredText();
    }

    @Entity(name = "EmbColWrapped")
    @Access(AccessType.FIELD)
    public static class Wrapped {
        @Id
        private long id = 1;
        @Embedded
        private Wrapper wrapper = new Wrapper();

        void wrap(DeferredText content) {
            Wrapper replacement = new Wrapper();
            replacement.stamp = "v2";
            replacement.content = content;
            wrapper = replacement;
        }
    }

    @Entity(name = "EmbColDeferred")
    @Access(AccessType.FIELD)
    public static class DeferredOwner {
        @Id
        private long id = 1;
        @Embedded
        private DeferredText content = new DeferredText();
    }

    @Emf(name = "wrappedEmf", createTables = DDLGen.DROP_CREATE, classes = {Wrapped.class, Wrapper.class, DeferredText.class})
    private EntityManagerFactory wrappedEmf;

    @Emf(name = "deferredEmf", createTables = DDLGen.DROP_CREATE, classes = {DeferredOwner.class, DeferredText.class})
    private EntityManagerFactory deferredEmf;

    @Emf(name = "directEmf", createTables = DDLGen.DROP_CREATE, classes = {Direct.class, Inner.class, Item.class})
    private EntityManagerFactory directEmf;

    @Emf(name = "nestedEmf", createTables = DDLGen.DROP_CREATE, classes = {Nested.class, Outer.class, Inner.class, Item.class})
    private EntityManagerFactory nestedEmf;

    @Emf(name = "pairEmf", createTables = DDLGen.DROP_CREATE, classes = {Pair.class, Group.class, GroupHolder.class, Item.class})
    private EntityManagerFactory pairEmf;

    @Emf(name = "codedEmf", createTables = DDLGen.DROP_CREATE, classes = {Coded.class, CodesHolder.class, Codes.class, MoreCodes.class, Price.class, Amount.class, Fee.class})
    private EntityManagerFactory codedEmf;

    @Emf(name = "mixedEmf", createTables = DDLGen.DROP_CREATE, classes = {Mixed.class, MixedHolder.class, ObjectTracked.class, NotTracked.class, Fee.class, Amount.class})
    private EntityManagerFactory mixedEmf;

    @Emf(name = "objectEmf", createTables = DDLGen.DROP_CREATE, classes = {ObjectOwner.class, Outer.class, Inner.class, Item.class})
    private EntityManagerFactory objectEmf;

    @Emf(name = "shapeEmf", createTables = DDLGen.DROP_CREATE, classes = {ShapeOwner.class, BoxOwner.class, ShapeBox.class, Shape.class, NamedShape.class, ColoredShape.class, Details.class, Item.class},
            properties = @Property(name = PersistenceUnitProperties.SESSION_CUSTOMIZER, value = "org.eclipse.persistence.jpa.test.mapping.TestEmbeddableCollectionChanges$ShapeCustomizer"))
    private EntityManagerFactory shapeEmf;

    @Emf(name = "trackedShapeEmf", createTables = DDLGen.DROP_CREATE, classes = {ShapeOwner.class, BoxOwner.class, ShapeBox.class, Shape.class, NamedShape.class, ColoredShape.class, Details.class, Item.class},
            properties = @Property(name = PersistenceUnitProperties.SESSION_CUSTOMIZER, value = "org.eclipse.persistence.jpa.test.mapping.TestEmbeddableCollectionChanges$ObjectTrackedShapeCustomizer"))
    private EntityManagerFactory trackedShapeEmf;

    @Emf(name = "taggedEmf", createTables = DDLGen.DROP_CREATE,
            classes = {TaggedOwner.class, TaggedBox.class, Tagged.class, MarkedTagged.class, UntrackedTagged.class, MarkedOwner.class, Mark.class, Item.class},
            properties = @Property(name = PersistenceUnitProperties.SESSION_CUSTOMIZER,
                    value = "org.eclipse.persistence.jpa.test.mapping.TestEmbeddableCollectionChanges$TaggedCustomizer"))
    private EntityManagerFactory taggedEmf;

    @Emf(name = "deferredTaggedEmf", createTables = DDLGen.DROP_CREATE,
            classes = {TaggedOwner.class, TaggedBox.class, Tagged.class, MarkedTagged.class, UntrackedTagged.class, MarkedOwner.class, Mark.class, Item.class},
            properties = @Property(name = PersistenceUnitProperties.SESSION_CUSTOMIZER,
                    value = "org.eclipse.persistence.jpa.test.mapping.TestEmbeddableCollectionChanges$DeferredTaggedCustomizer"))
    private EntityManagerFactory deferredTaggedEmf;

    @Emf(name = "datedEmf", createTables = DDLGen.DROP_CREATE, classes = {DatedOwner.class, DatedBox.class, Dated.class},
            properties = @Property(name = PersistenceUnitProperties.SESSION_CUSTOMIZER,
                    value = "org.eclipse.persistence.jpa.test.mapping.TestEmbeddableCollectionChanges$DatedCustomizer"))
    private EntityManagerFactory datedEmf;

    @Emf(name = "keyedEmf", createTables = DDLGen.DROP_CREATE, classes = {KeyedOwner.class, Keyed.class, Item.class})
    private EntityManagerFactory keyedEmf;

    /** Another server with the same database. */
    @Emf(name = "otherServerEmf", createTables = DDLGen.NONE, classes = {Direct.class, Inner.class, Item.class},
            properties = @Property(name = PersistenceUnitProperties.SESSION_NAME, value = "embColOtherServer"))
    private EntityManagerFactory otherServerEmf;

    @Test
    public void testAdd() {
        verify(inner -> inner.add("c"), "text", "a", "b", "c");
    }

    @Test
    public void testRemove() {
        verify(inner -> inner.remove("a"), "text", "b");
    }

    @Test
    public void testClear() {
        verify(Inner::clear, "text");
    }

    @Test
    public void testReplaceCollections() {
        verify(inner -> inner.replace("c", "d"), "text", "c", "d");
    }

    @Test
    public void testChangeReplacedCollections() {
        verify(inner -> {
            inner.replace("c", "d");
            inner.add("e");
        }, "text", "c", "d", "e");
    }

    @Test
    public void testSetCollectionsToNull() {
        verify(Inner::setToNull, "text");
    }

    @Test
    public void testChangeTogetherWithText() {
        verify(inner -> {
            inner.setText("changed");
            inner.add("c");
        }, "changed", "a", "b", "c");
    }

    @Test
    public void testChangeAfterFlush() {
        // An ordered list that changes between flushes gets wrong values in the shared cache, also without an embeddable.
        Inner expected = Inner.of("a", "b");
        expected.removeUnordered("a");
        expected.addUnordered("c");
        expected.addUnordered("d");
        verifyOwner((em, owner) -> {
            owner.getInner().addUnordered("c");
            em.flush();
            owner.getInner().removeUnordered("a");
            em.flush();
            owner.getInner().addUnordered("d");
        }, expected);
    }

    @Test
    public void testChangeAfterRefresh() {
        verifyOwner((em, owner) -> {
            owner.getInner().setText("discarded");
            owner.getInner().remove("a");
            em.refresh(owner);
            owner.getInner().add("c");
        }, "text", "a", "b", "c");
    }

    @Test
    public void testChangeNewEmbeddable() {
        verifyOwner((em, owner) -> {
            owner.setInner(Inner.of("c", "d"));
            owner.getInner().remove("c");
            owner.getInner().add("e");
        }, "text", "d", "e");
    }

    @Test
    public void testChangeNewEmbeddableTwice() {
        verifyOwner((em, owner) -> {
            owner.getInner().add("c");
            owner.setInner(Inner.of("c", "d"));
            owner.getInner().add("e");
            owner.setInner(Inner.of("d", "e"));
        }, "text", "d", "e");
    }

    @Test
    public void testChangeSharedCollections() {
        verifyOwner((em, owner) -> {
            owner.getInner().add("c");
            owner.setInner(Inner.sharing(owner.getInner()));
            owner.getInner().add("d");
            owner.getInner().remove("a");
        }, "text", "b", "c", "d");
    }

    @Test
    public void testChangeSharedCollectionsOfNewEmbeddable() {
        verifyOwner((em, owner) -> {
            owner.setInner(Inner.of("c", "d"));
            owner.setInner(Inner.sharing(owner.getInner()));
            owner.getInner().add("e");
        }, "text", "c", "d", "e");
    }

    @Test
    public void testClearSharedCollections() {
        verifyOwner((em, owner) -> {
            owner.setInner(Inner.sharing(owner.getInner()));
            owner.getInner().clear();
        }, "text");
    }

    @Test
    public void testSetPreviousEmbeddableAgain() {
        verifyOwner((em, owner) -> {
            Inner previous = owner.getInner();
            owner.setInner(Inner.of("c"));
            previous.remove("a");
            previous.setText("changed");
            owner.setInner(previous);
            previous.add("d");
        }, "changed", "b", "d");
    }

    @Test
    public void testSetEmbeddableToNullAndNewOne() {
        verifyOwner((em, owner) -> {
            owner.setInner(null);
            owner.setInner(Inner.of("c", "d"));
        }, "text", "c", "d");
    }

    @Test
    public void testSetNestedEmbeddableToNullAndNewOne() {
        verify(nestedEmf, Nested::new, (em, owner) -> {
            Nested nested = (Nested) owner;
            nested.setInner(null);
            nested.setNestedInner(Inner.of("c", "d"));
        }, Inner.of("c", "d").toString());
    }

    @Test
    public void testChangeTextOfSharedNestedEmbeddable() {
        verifyOwner((em, owner) -> {
            Inner inner = owner.getInner();
            owner.setInner(inner);
            inner.setText("changed");
        }, "changed", "a", "b");
    }

    @Test
    public void testSwapEmbeddables() {
        verifySwap(1, "changed [b, c, e][b, c, e][b, c, e]{b=b, c=c, e=e}[b, c, e]", "text [a, b, d][a, b, d][a, b, d]{a=a, b=b, d=d}[a, b, d]");
    }

    @Test
    public void testSwapEmbeddablesTwice() {
        verifySwap(2, "changed [a, b, e][a, b, e][a, b, e]{a=a, b=b, e=e}[a, b, e]", "text [b, c, d][b, c, d][b, c, d]{b=b, c=c, d=d}[b, c, d]");
    }

    @Test
    public void testSwapNestedEmbeddables() {
        assumeTrue(new Nested() instanceof PersistenceWeaved);
        deleteAll();
        inTransaction(nestedEmf, em -> {
            for (long id = 1; id <= 2; id++) {
                Nested nested = new Nested(id);
                nested.setInner(id == 1 ? Inner.of("a", "b") : Inner.of("c"));
                em.persist(nested);
            }
        });
        inTransaction(nestedEmf, em -> {
            Nested first = em.find(Nested.class, 1L);
            Nested second = em.find(Nested.class, 2L);
            Inner previous = first.getInner();
            first.setNestedInner(second.getInner());
            second.setNestedInner(previous);
            // Then the first entity gets a new outer embeddable with the same inner one.
            first.setInner(first.getInner());
        });
        nestedEmf.getCache().evictAll();
        inTransaction(nestedEmf, em -> {
            assertEquals(Inner.of("c").toString(), em.find(Nested.class, 1L).getInner().toString());
            assertEquals(Inner.of("a", "b").toString(), em.find(Nested.class, 2L).getInner().toString());
        });
    }

    /** The first entity changes the embeddable of the second one, before the second one gets another embeddable. */
    @Test
    public void testChangeMovedEmbeddable() {
        for (boolean twice : List.of(false, true)) {
            createTwo();
            inTransaction(directEmf, em -> em.find(Direct.class, 2L).getInner().setText("second"));
            inTransaction(directEmf, em -> {
                Direct first = em.find(Direct.class, 1L);
                Direct second = em.find(Direct.class, 2L);
                first.setInner(second.getInner());
                first.getInner().setText("text");
                second.setInner(Inner.of("d"));
                if (twice) {
                    second.setInner(Inner.of("e"));
                }
            });
            directEmf.getCache().evictAll();
            inTransaction(directEmf, em -> assertEquals(Inner.of(twice ? "e" : "d").toString(), em.find(Direct.class, 2L).getInner().toString()));
        }
    }

    @Test
    public void testSwapEmbeddablesOfOneEntity() {
        verifyPair((em, pair) -> {
            pair.swap();
            pair.getFirst().add("d");
        }, "[b, c, d] [a] [n]");
        verifyPair((em, pair) -> {
            pair.swap();
            pair.getFirst().add("d");
            pair.swap();
        }, "[a] [b, c, d] [n]");
    }

    @Test
    public void testSwapWithNestedEmbeddable() {
        verifyPair((em, pair) -> {
            pair.swapWithNested();
            pair.getFirst().add("d");
        }, "[d, n] [b, c] [a]");
        verifyPair((em, pair) -> {
            pair.swapWithNested();
            pair.swapBackWithNested();
            pair.getFirst().add("d");
            pair.holder.getGroup().add("e");
        }, "[a, d] [b, c] [e, n]");
    }

    @Test
    public void testNewEmbeddableWithPropertyAccess() {
        verifyPair((em, pair) -> {
            pair.setFirst(Group.of("d"));
            em.flush();
            pair.getFirst().add("e");
        }, "[d, e] [b, c] [n]");
    }

    @Test
    public void testChangeSharedNestedEmbeddable() {
        verifyOwner((em, owner) -> {
            Inner inner = owner.getInner();
            inner.add("c");
            // The nested entity gets a new outer embeddable with the same inner one.
            owner.setInner(inner);
            inner.add("d");
            inner.setText("changed");
        }, "changed", "a", "b", "c", "d");
    }

    @Test
    public void testSetOwnMapToNull() {
        create(directEmf, new Direct());
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).setOwn(new HashMap<>(Map.of("a", "a"))));
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).setOwn(null));
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> assertEquals(0, em.find(Direct.class, 1L).ownSize()));
    }

    /** The other entity still has to save the changes of its own list. */
    @Test
    public void testEmbeddableWithListOfOtherEntity() {
        for (int flushes = 0; flushes < 3; flushes++) {
            int count = flushes;
            createTwo();
            inTransaction(directEmf, em -> em.find(Direct.class, 2L).getTags().add("a"));
            inTransaction(directEmf, em -> {
                Direct first = em.find(Direct.class, 1L);
                Direct second = em.find(Direct.class, 2L);
                first.setInner(innerWithList(second.getTags()));
                for (int i = 0; i < count; i++) {
                    em.flush();
                    if (i > 0) {
                        first.setInner(innerWithList(second.getTags()));
                    }
                }
                second.getTags().add("b");
            });
            directEmf.getCache().evictAll();
            inTransaction(directEmf, em -> assertEquals(count + " flushes", Set.of("a", "b"), new HashSet<>(em.find(Direct.class, 2L).getTags())));
        }
    }

    @Test
    public void testEmbeddableWithListOfOtherEmbeddable() {
        createTwo();
        inTransaction(directEmf, em -> {
            Direct first = em.find(Direct.class, 1L);
            Direct second = em.find(Direct.class, 2L);
            first.setInner(innerWithList(second.getInner().list));
            second.getInner().list.add("d");
        });
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> {
            for (long id = 1; id <= 2; id++) {
                assertEquals(Set.of("b", "c", "d"), new HashSet<>(em.find(Direct.class, id).getInner().list));
            }
        });
    }

    @Test
    public void testMoveListOfEntityToEmbeddable() {
        // Without weaving, the change after the flush is not saved correctly.
        assumeTrue(new Direct() instanceof PersistenceWeaved);
        create(directEmf, new Direct());
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).getTags().add("a"));
        inTransaction(directEmf, em -> {
            Direct direct = em.find(Direct.class, 1L);
            List<String> tags = direct.getTags();
            direct.setTags(new ArrayList<>());
            direct.setInner(innerWithList(tags));
            em.flush();
            tags.add("b");
        });
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> {
            assertEquals(List.of(), new ArrayList<>(em.find(Direct.class, 1L).getTags()));
            assertEquals(Set.of("a", "b"), new HashSet<>(em.find(Direct.class, 1L).getInner().list));
        });
    }

    /** The new outer embeddable has the same inner one, then the original outer embeddable is set again. */
    @Test
    public void testSetPreviousOuterEmbeddableAgain() {
        BiConsumer<EntityManager, Nested> nothing = (em, nested) -> { };
        BiConsumer<EntityManager, Nested> addition = (em, nested) -> nested.getInner().add("c");
        BiConsumer<EntityManager, Nested> text = (em, nested) -> nested.getInner().setText("changed");
        BiConsumer<EntityManager, Nested> replacement = (em, nested) -> nested.setNestedInner(Inner.of("c", "d"));
        verifyPreviousOuter(nothing, nothing, "text", "a", "b");
        verifyPreviousOuter(nothing, text, "changed", "a", "b");
        verifyPreviousOuter(text, nothing, "changed", "a", "b");
        verifyPreviousOuter(nothing, addition, "text", "a", "b", "c");
        verifyPreviousOuter(addition, text, "changed", "a", "b", "c");
        verifyPreviousOuter((em, nested) -> {
            nested.getInner().setText("changed");
            em.flush();
        }, nothing, "changed", "a", "b");
        verifyPreviousOuter(replacement, nothing, "text", "c", "d");
    }

    private void verifyPreviousOuter(BiConsumer<EntityManager, Nested> before, BiConsumer<EntityManager, Nested> between, String text, String... values) {
        Inner expected = Inner.of(values);
        expected.setText(text);
        verify(nestedEmf, Nested::new, (em, owner) -> {
            Nested nested = (Nested) owner;
            before.accept(em, nested);
            Outer previous = nested.getOuter();
            nested.setInner(nested.getInner());
            between.accept(em, nested);
            nested.setOuter(previous);
        }, expected.toString());
        inTransaction(nestedEmf, em -> assertEquals("duplicate rows", values.length, em.find(Nested.class, 1L).getInner().list.size()));
    }

    @Test
    public void testAddDuplicateToListThatIsNotLoaded() {
        create(directEmf, new Direct());
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).getInner().add("a"));
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> {
            List<String> list = em.find(Direct.class, 1L).getInner().list;
            list.add("a");
            assertEquals(List.of("a", "a"), new ArrayList<>(list));
        });
        inTransaction(directEmf, em -> assertEquals(List.of("a", "a"), new ArrayList<>(em.find(Direct.class, 1L).getInner().list)));
    }

    /** The order can be wrong, also without an embeddable, but the list must not get other objects. */
    @Test
    public void testChangeOrderedListAfterFlush() {
        create(directEmf, new Direct());
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).getInner().replace("a", "b"));
        inTransaction(directEmf, em -> {
            Inner inner = em.find(Direct.class, 1L).getInner();
            inner.ordered.remove("a");
            em.flush();
            inner.ordered.add("c");
        });
        inTransaction(directEmf, em -> {
            for (Object value : em.find(Direct.class, 1L).getInner().ordered) {
                assertEquals(String.class, value.getClass());
            }
        });
    }

    @Test
    public void testChangeLabelOfSwappedEmbeddables() {
        verifyLabels(pair -> {
            pair.swap();
            pair.getFirst().setLabel("changed");
        }, "changed", "label", "label");
        verifyLabels(pair -> {
            pair.swapWithNested();
            pair.getFirst().setLabel("changed");
            pair.holder.getGroup().setLabel("nested");
        }, "changed", "label", "nested");
    }

    private void verifyLabels(Consumer<Pair> change, String... expected) {
        create(pairEmf, new Pair());
        inTransaction(pairEmf, em -> change.accept(em.find(Pair.class, 1L)));
        pairEmf.getCache().evictAll();
        inTransaction(pairEmf, em -> {
            Pair pair = em.find(Pair.class, 1L);
            assertEquals(List.of(expected), List.of(pair.getFirst().getLabel(), pair.second.getLabel(), pair.holder.getGroup().getLabel()));
        });
    }

    /** The entity is not compared, so each change of the value has to be recorded. */
    @Test
    public void testObjectTrackedValue() {
        verifyMixed(mixed -> {
            mixed.holder.value.setText("new");
            mixed.holder.value.setText("changed");
        });
        verifyMixed(mixed -> {
            MixedHolder holder = new MixedHolder();
            holder.value.setText("changed");
            mixed.setHolder(holder);
        });
        verifyMixed(mixed -> {
            MixedHolder holder = new MixedHolder();
            holder.value.setText("new");
            mixed.setHolder(holder);
            holder.value.setText("changed");
        });
    }

    @Test
    public void testSetPreviousEmbeddableWithUntrackedOneAgain() {
        Mixed created = new Mixed();
        created.holder.notTracked.untrackedValues.add("a");
        create(mixedEmf, created);
        inTransaction(mixedEmf, em -> {
            Mixed mixed = em.find(Mixed.class, 1L);
            MixedHolder previous = mixed.holder;
            mixed.setHolder(new MixedHolder());
            mixed.setHolder(previous);
        });
        mixedEmf.getCache().evictAll();
        inTransaction(mixedEmf, em -> assertEquals(List.of("a"), new ArrayList<>(em.find(Mixed.class, 1L).holder.notTracked.untrackedValues)));
    }

    /** The second value must be compared with the one in the database, not with the first one. */
    @Test
    public void testReplaceUntrackedEmbeddableTwice() {
        Mixed created = new Mixed();
        created.holder.notTracked.untrackedValues.add("a");
        create(mixedEmf, created);
        inTransaction(mixedEmf, em -> {
            Mixed mixed = em.find(Mixed.class, 1L);
            mixed.holder.setNotTracked("b", "c");
            mixed.holder.setNotTracked("a", "c");
        });
        mixedEmf.getCache().evictAll();
        inTransaction(mixedEmf, em -> assertEquals(Set.of("a", "c"), new HashSet<>(em.find(Mixed.class, 1L).holder.notTracked.untrackedValues)));
        inTransaction(mixedEmf, em -> assertEquals("duplicate rows", 2, em.find(Mixed.class, 1L).holder.notTracked.untrackedValues.size()));
    }

    /** The list is the same again, but the flush had a change record for it. */
    @Test
    public void testReplaceEmbeddableAfterFlushWithoutChange() {
        create(directEmf, new Direct());
        inTransaction(directEmf, em -> em.find(Direct.class, 1L).getInner().add("a"));
        inTransaction(directEmf, em -> {
            Direct direct = em.find(Direct.class, 1L);
            direct.getInner().insertAndRemove("b");
            em.flush();
            direct.setInner(new Inner());
        });
        inTransaction(directEmf, em -> assertEquals("cache", new Inner().toString(), em.find(Direct.class, 1L).getInner().toString()));
    }

    /** An embeddable with a collection must not be null, so the merge fails. The cache must not have the change. */
    @Test
    public void testMergeNullAfterChange() {
        for (boolean refresh : List.of(false, true)) {
            Direct created = new Direct();
            created.setInner(Inner.of("a", "b"));
            create(directEmf, created);
            assertThrows(RollbackException.class, () -> inTransaction(directEmf, em -> {
                Direct direct = em.find(Direct.class, 1L);
                if (refresh) {
                    em.refresh(direct);
                }
                direct.getInner().add("c");
                Direct detached = new Direct();
                detached.setInner(null);
                em.merge(detached);
            }));
            String[] cached = new String[1];
            inTransaction(directEmf, em -> cached[0] = String.valueOf(em.find(Direct.class, 1L).getInner()));
            directEmf.getCache().evictAll();
            inTransaction(directEmf, em -> assertEquals("refresh " + refresh,
                    String.valueOf(em.find(Direct.class, 1L).getInner()), cached[0]));
        }
    }

    /** A merge sets the nested embeddable to null without an event. The next one still has to replace the rows. */
    @Test
    public void testReplaceOuterEmbeddableAfterMergeOfNull() {
        assumeTrue(new Nested() instanceof PersistenceWeaved);
        Nested created = new Nested();
        created.setNestedInner(Inner.of("a", "b"));
        create(nestedEmf, created);
        inTransaction(nestedEmf, em -> {
            Nested nested = em.find(Nested.class, 1L);
            nested.setNestedInner(Inner.of("c"));
            Nested detached = new Nested();
            detached.setNestedInner(null);
            em.merge(detached);
            Outer outer = new Outer();
            outer.setInner(Inner.of("d"));
            nested.setOuter(outer);
        });
        for (boolean evict : List.of(false, true)) {
            if (evict) {
                nestedEmf.getCache().evictAll();
            }
            inTransaction(nestedEmf, em -> assertEquals("evict " + evict,
                    Inner.of("d").toString(), em.find(Nested.class, 1L).getInner().toString()));
        }
    }

    /** The second merge fails, too. The previous embeddable is used again in between. */
    @Test
    public void testMergeNullTwice() {
        Direct created = new Direct();
        created.setInner(Inner.of("a", "b"));
        create(directEmf, created);
        assertThrows(RollbackException.class, () -> inTransaction(directEmf, em -> {
            Direct direct = em.find(Direct.class, 1L);
            Inner previous = direct.getInner();
            Direct detached = new Direct();
            detached.setInner(null);
            em.merge(detached);
            direct.setInner(previous);
            previous.add("c");
            em.merge(detached);
        }));
        String[] cached = new String[1];
        inTransaction(directEmf, em -> cached[0] = String.valueOf(em.find(Direct.class, 1L).getInner()));
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> assertEquals(String.valueOf(em.find(Direct.class, 1L).getInner()), cached[0]));
    }

    /** The same for an embeddable that has the collection in a nested one. */
    @Test
    public void testMergeNullAfterNestedChange() {
        Nested created = new Nested();
        created.setNestedInner(Inner.of("a", "b"));
        create(nestedEmf, created);
        assertThrows(RollbackException.class, () -> inTransaction(nestedEmf, em -> {
            em.find(Nested.class, 1L).getInner().add("c");
            Nested detached = new Nested();
            detached.setOuter(null);
            em.merge(detached);
        }));
        String[] cached = new String[1];
        inTransaction(nestedEmf, em -> cached[0] = describeInner(em.find(Nested.class, 1L)));
        nestedEmf.getCache().evictAll();
        inTransaction(nestedEmf, em -> assertEquals(describeInner(em.find(Nested.class, 1L)), cached[0]));
    }

    private static String describeInner(Nested nested) {
        return nested.getOuter() == null ? null : String.valueOf(nested.getInner());
    }

    /** The first entity takes the nested embeddable of the second one, before the outer embeddables are swapped. */
    @Test
    public void testSwapOuterAfterMoveOfNestedEmbeddable() {
        assumeTrue(new Nested() instanceof PersistenceWeaved);
        deleteAll();
        inTransaction(nestedEmf, em -> {
            for (long id = 1; id <= 2; id++) {
                Nested nested = new Nested(id);
                nested.setInner(id == 1 ? Inner.of("a", "b") : Inner.of("c"));
                em.persist(nested);
            }
        });
        inTransaction(nestedEmf, em -> {
            Nested first = em.find(Nested.class, 1L);
            Nested second = em.find(Nested.class, 2L);
            first.setInner(second.getInner());
            Outer previous = first.getOuter();
            first.setOuter(second.getOuter());
            second.setOuter(previous);
            first.setNestedInner(Inner.of("d"));
        });
        for (boolean evict : List.of(false, true)) {
            if (evict) {
                nestedEmf.getCache().evictAll();
            }
            inTransaction(nestedEmf, em -> {
                assertEquals(Inner.of("d").toString(), em.find(Nested.class, 1L).getInner().toString());
                assertEquals(Inner.of("c").toString(), em.find(Nested.class, 2L).getInner().toString());
            });
        }
    }

    /** After the swap, both entities get a new outer embeddable, the first one with the inner one of the second. */
    @Test
    public void testReplaceSwappedOuterEmbeddables() {
        assumeTrue(new Nested() instanceof PersistenceWeaved);
        deleteAll();
        inTransaction(nestedEmf, em -> {
            for (long id = 1; id <= 2; id++) {
                Nested nested = new Nested(id);
                nested.setInner(id == 1 ? Inner.of("a", "b") : Inner.of("c"));
                em.persist(nested);
            }
        });
        inTransaction(nestedEmf, em -> {
            Nested first = em.find(Nested.class, 1L);
            Nested second = em.find(Nested.class, 2L);
            Outer previous = first.getOuter();
            first.setOuter(second.getOuter());
            second.setOuter(previous);
            first.setInner(second.getInner());
            second.setInner(Inner.of("d"));
        });
        for (boolean evict : List.of(false, true)) {
            if (evict) {
                nestedEmf.getCache().evictAll();
            }
            inTransaction(nestedEmf, em -> {
                assertEquals(Inner.of("a", "b").toString(), em.find(Nested.class, 1L).getInner().toString());
                assertEquals(Inner.of("d").toString(), em.find(Nested.class, 2L).getInner().toString());
            });
        }
    }

    /** The database still has the first value, although the previous object has another one. */
    @Test
    public void testSetNestedEmbeddableToNullTwice() {
        Mixed created = new Mixed();
        created.holder.setFee(new Fee());
        create(mixedEmf, created);
        inTransaction(mixedEmf, em -> {
            Mixed mixed = em.find(Mixed.class, 1L);
            mixed.holder.setFee(null);
            mixed.holder.setFee(Fee.withoutAmount());
            mixed.setHolder(new MixedHolder());
        });
        mixedEmf.getCache().evictAll();
        inTransaction(mixedEmf, em -> assertNull(em.find(Mixed.class, 1L).holder.fee));
    }

    /** The first entity must not compare with the embeddable that the other one has changed. */
    @Test
    public void testSwapChangedEmbeddableAndNewOne() {
        createTwo();
        Inner replacement = Inner.of("d");
        replacement.setText(null);
        inTransaction(directEmf, em -> {
            Direct first = em.find(Direct.class, 1L);
            Direct second = em.find(Direct.class, 2L);
            Inner previous = first.getInner();
            previous.add("e");
            first.setInner(second.getInner());
            second.setInner(previous);
            first.setInner(replacement);
        });
        directEmf.getCache().evictAll();
        inTransaction(directEmf, em -> assertEquals(replacement.toString(), em.find(Direct.class, 1L).getInner().toString()));
    }

    /** A merge sets the embeddable to null without an event. */
    @Test
    public void testMergeNullAndNewEmbeddable() {
        verifyOwner((em, owner) -> {
            if (owner instanceof Direct) {
                owner.getInner().setText("changed");
                Direct detached = new Direct();
                detached.setInner(null);
                em.merge(detached);
            }
            owner.setInner(Inner.of("c", "d"));
        }, "text", "c", "d");
    }

    /** A listener can ask for the old value, also if another entity has it now. */
    @Test
    public void testOldValueOfSwappedEmbeddables() {
        createTwo();
        List<Object> oldValues = new ArrayList<>();
        SessionEventAdapter listener = new SessionEventAdapter() {
            @Override
            public void postCalculateUnitOfWorkChangeSet(SessionEvent event) {
                UnitOfWorkChangeSet changes = (UnitOfWorkChangeSet) event.getProperty("UnitOfWorkChangeSet");
                changes.getAllChangeSets().values().stream().filter(change -> change.getClassName().equals(Direct.class.getName()))
                        .forEach(change -> oldValues.add(change.getChangesForAttributeNamed("inner").getOldValue()));
            }
        };
        ServerSession session = directEmf.unwrap(ServerSession.class);
        session.getEventManager().addListener(listener);
        try {
            swap(1);
        } finally {
            session.getEventManager().removeListener(listener);
        }
        assertEquals(2, oldValues.size());
        oldValues.forEach(value -> assertEquals(Inner.class, value == null ? null : value.getClass()));
    }

    @Test
    public void testChangeClassOfEmbeddable() {
        // Without weaving, it is compared.
        assumeTrue(new ShapeOwner() instanceof PersistenceWeaved);
        verifyShape((em, owner) -> owner.setShape(Shape.of(em, new NamedShape(), "b", "c")), "b", "c");
        verifyShape((em, owner) -> owner.setShape(Shape.of(em, new NamedShape(), "a", "b")), "a", "b");
        verifyShape((em, owner) -> {
            Shape previous = owner.getShape();
            owner.setShape(new NamedShape());
            owner.setShape(previous);
        }, "a", "b");
        verifyShape((em, owner) -> {
            Shape previous = owner.getShape();
            owner.setShape(new ColoredShape());
            owner.setShape(new NamedShape());
            previous.getCorners().add(em.find(Item.class, "c"));
            owner.setShape(previous);
        }, "a", "b", "c");
    }

    @Test
    public void testChangeClassOfEmbeddableAfterFlush() {
        assumeTrue(new ShapeOwner() instanceof PersistenceWeaved);
        verifyShape((em, owner) -> {
            owner.getShape().getCorners().add(em.find(Item.class, "c"));
            em.flush();
            owner.setShape(Shape.of(em, new NamedShape(), "c"));
        }, "c");
        verifyShape((em, owner) -> {
            owner.setShape(Shape.of(em, new NamedShape(), "b", "c"));
            em.flush();
            owner.setShape(Shape.of(em, new Shape(), "a", "c"));
        }, "a", "c");
    }

    private void verifyShape(BiConsumer<EntityManager, ShapeOwner> change, String... expected) {
        verifyShape(shapeEmf, change, expected);
        verifyShape(trackedShapeEmf, change, expected);
    }

    private void verifyShape(EntityManagerFactory shapeEmf, BiConsumer<EntityManager, ShapeOwner> change, String... expected) {
        deleteAll();
        inTransaction(shapeEmf, em -> {
            List.of("a", "b", "c").forEach(id -> em.persist(new Item(id)));
            ShapeOwner created = new ShapeOwner();
            created.shape = Shape.of(em, new ColoredShape(), "a", "b");
            em.persist(created);
        });
        Class<?>[] type = new Class<?>[1];
        inTransaction(shapeEmf, em -> {
            ShapeOwner owner = em.find(ShapeOwner.class, 1L);
            change.accept(em, owner);
            type[0] = owner.getShape().getClass();
        });
        inTransaction(shapeEmf, em -> {
            assertEquals("cache", Set.of(expected), em.find(ShapeOwner.class, 1L).getShape().getIds());
            assertEquals("cache", type[0], em.find(ShapeOwner.class, 1L).getShape().getClass());
        });
        shapeEmf.getCache().evictAll();
        inTransaction(shapeEmf, em -> assertEquals("database", Set.of(expected), em.find(ShapeOwner.class, 1L).getShape().getIds()));
    }

    /** Nothing has changed, but the commit failed after it had written to the database. */
    @Test
    public void testReplaceEmbeddableByCopyAfterRefresh() {
        KeyedOwner created = new KeyedOwner();
        inTransaction(keyedEmf, em -> {
            Item item = new Item("a");
            em.persist(item);
            created.keyed.keyed.put("key", item);
            em.persist(created);
        });
        keyedEmf.getCache().evictAll();
        inTransaction(keyedEmf, em -> {
            KeyedOwner owner = em.find(KeyedOwner.class, 1L);
            em.refresh(owner);
            owner.replaceKeyed();
        });
        inTransaction(keyedEmf, em -> assertEquals(Set.of("key"), em.find(KeyedOwner.class, 1L).keyed.keyed.keySet()));
    }

    /** The second change must not be reported to the listener of the first flush, too. */
    @Test
    public void testReplaceEmbeddableAfterSecondMapChange() {
        KeyedOwner created = new KeyedOwner();
        inTransaction(keyedEmf, em -> {
            for (String id : List.of("a", "b")) {
                em.persist(new Item(id));
            }
            created.keyed.keyed.put("key", em.find(Item.class, "a"));
            em.persist(created);
        });
        inTransaction(keyedEmf, em -> {
            KeyedOwner owner = em.find(KeyedOwner.class, 1L);
            owner.keyed.keyed.put("other", em.find(Item.class, "b"));
            em.flush();
            owner.keyed.keyed.put("moved", owner.keyed.keyed.remove("key"));
            owner.clearKeyed();
        });
        inTransaction(keyedEmf, em -> assertEquals("cache", Set.of(), em.find(KeyedOwner.class, 1L).keyed.keyed.keySet()));
        keyedEmf.getCache().evictAll();
        inTransaction(keyedEmf, em -> assertEquals("database", Set.of(), em.find(KeyedOwner.class, 1L).keyed.keyed.keySet()));
    }

    private void verifyMixed(Consumer<Mixed> change) {
        create(mixedEmf, new Mixed());
        inTransaction(mixedEmf, em -> change.accept(em.find(Mixed.class, 1L)));
        mixedEmf.getCache().evictAll();
        inTransaction(mixedEmf, em -> assertEquals("changed", em.find(Mixed.class, 1L).holder.value.text));
    }

    @Test
    public void testNestedCollectionsOfObjectTrackedEntity() {
        verify(objectEmf, ObjectOwner::new, (em, owner) -> owner.getInner().add("c"), Inner.of("a", "b", "c").toString());
        verify(objectEmf, ObjectOwner::new, (em, owner) -> owner.setInner(Inner.of("c", "d")), Inner.of("c", "d").toString());
    }

    /** The new record is compared on commit, as one that replaces a record directly. */
    @Test
    public void testChangeRecordCollectionAfterReplacingHolder() {
        verifyCoded((first, second) -> {
            first.setHolder(CodesHolder.of("c"));
            first.getHolder().codes.codeValues().add("d");
        }, "c[c, d]c[c]", "a[a, b]a[a, b]");
        verifyCoded((first, second) -> {
            first.setHolder(CodesHolder.of("a", "b"));
            first.getHolder().codes.codeValues().add("d");
        }, "a[a, b, d]a[a, b]", "a[a, b]a[a, b]");
        verifyCoded((first, second) -> {
            first.setHolder(CodesHolder.of("c", "d"));
            first.getHolder().codes.codeValues().remove("d");
        }, "c[c]c[c, d]", "a[a, b]a[a, b]");
        verifyCoded((first, second) -> {
            first.setHolder(CodesHolder.of("c"));
            first.getHolder().codes.more().moreValues().add("d");
        }, "c[c]c[c, d]", "a[a, b]a[a, b]");
        // The same record again, in another holder.
        verifyCoded((first, second) -> {
            CodesHolder previous = CodesHolder.of("c", "d");
            first.setHolder(previous);
            CodesHolder holder = new CodesHolder();
            holder.codes = previous.codes;
            first.setHolder(holder);
        }, "c[c, d]c[c, d]", "a[a, b]a[a, b]");
    }

    @Test
    public void testChangeDeferredEmbeddableAndWrapIt() {
        create(wrappedEmf, new Wrapped());
        inTransaction(wrappedEmf, em -> {
            Wrapped wrapped = em.find(Wrapped.class, 1L);
            DeferredText content = wrapped.wrapper.content;
            content.deferredText = "new";
            wrapped.wrap(content);
        });
        wrappedEmf.getCache().evictAll();
        inTransaction(wrappedEmf, em -> {
            Wrapper wrapper = em.find(Wrapped.class, 1L).wrapper;
            assertEquals("v2 new [saved]", wrapper.stamp + " " + wrapper.content.deferredText + " " + new ArrayList<>(wrapper.content.storedValues));
        });
    }

    /** The collection of the embeddable is not written again. A value changed there is not saved, as without wrapping. */
    @Test
    public void testChangeDeferredEmbeddableAfterWrappingIt() {
        for (boolean isChangedBefore : List.of(false, true)) {
            create(wrappedEmf, new Wrapped());
            inTransaction(wrappedEmf, em -> {
                Wrapped wrapped = em.find(Wrapped.class, 1L);
                DeferredText content = wrapped.wrapper.content;
                if (isChangedBefore) {
                    content.deferredText = "first";
                }
                wrapped.wrap(content);
                content.deferredText = "new";
            });
            wrappedEmf.getCache().evictAll();
            inTransaction(wrappedEmf, em -> assertEquals(List.of("saved"), new ArrayList<>(em.find(Wrapped.class, 1L).wrapper.content.storedValues)));
        }
    }

    /** The collection was changed in place, so nothing has reported it. */
    @Test
    public void testChangeCollectionOfDeferredEmbeddableAndWrapIt() {
        for (boolean isValueChanged : List.of(false, true)) {
            for (boolean isChangedAfter : List.of(false, true)) {
                create(wrappedEmf, new Wrapped());
                inTransaction(wrappedEmf, em -> {
                    Wrapped wrapped = em.find(Wrapped.class, 1L);
                    DeferredText content = wrapped.wrapper.content;
                    content.storedValues.add("added");
                    if (isValueChanged) {
                        content.deferredText = "new";
                    }
                    wrapped.wrap(content);
                    if (isChangedAfter) {
                        content.deferredText = "later";
                    }
                });
                wrappedEmf.getCache().evictAll();
                String message = "value " + isValueChanged + ", after " + isChangedAfter;
                inTransaction(wrappedEmf, em -> assertEquals(message, List.of("added", "saved"),
                        em.find(Wrapped.class, 1L).wrapper.content.storedValues.stream().sorted().toList()));
            }
        }
    }

    /** The new list does not know what is in the database. */
    @Test
    public void testReplaceCollectionOfDeferredEmbeddableAndWrapIt() {
        for (boolean isValueChanged : List.of(false, true)) {
            for (boolean isReplacedTwice : List.of(false, true)) {
                create(wrappedEmf, new Wrapped());
                inTransaction(wrappedEmf, em -> {
                    Wrapped wrapped = em.find(Wrapped.class, 1L);
                    DeferredText content = wrapped.wrapper.content;
                    if (isReplacedTwice) {
                        content.setStoredValues(new ArrayList<>(List.of("other")));
                    }
                    content.setStoredValues(new ArrayList<>(List.of("added")));
                    if (isValueChanged) {
                        content.deferredText = "new";
                    }
                    wrapped.wrap(content);
                });
                wrappedEmf.getCache().evictAll();
                String message = "value " + isValueChanged + ", twice " + isReplacedTwice;
                inTransaction(wrappedEmf, em -> assertEquals(message, List.of("added"),
                        new ArrayList<>(em.find(Wrapped.class, 1L).wrapper.content.storedValues)));
            }
        }
    }

    @Test
    public void testRemoveCollectionOfDeferredEmbeddableAndWrapIt() {
        for (List<String> replacement : Arrays.asList(null, new ArrayList<String>())) {
            create(wrappedEmf, new Wrapped());
            inTransaction(wrappedEmf, em -> {
                Wrapped wrapped = em.find(Wrapped.class, 1L);
                DeferredText content = wrapped.wrapper.content;
                content.setStoredValues(replacement);
                wrapped.wrap(content);
            });
            wrappedEmf.getCache().evictAll();
            inTransaction(wrappedEmf, em -> assertEquals(List.of(), new ArrayList<>(em.find(Wrapped.class, 1L).wrapper.content.storedValues)));
        }
    }

    /** The entity is not compared, so the embeddable has to report what has changed. */
    @Test
    public void testChangeDeferredEmbeddableInPlace() {
        verifyDeferred(content -> content.deferredText = "new", "new", "saved");
        verifyDeferred(content -> content.setStoredValues(new ArrayList<>(List.of("added"))), "old", "added");
        verifyDeferred(content -> content.setStoredValues(null), "old");
        verifyDeferred(content -> content.storedValues.add("added"), "old", "added", "saved");
        verifyDeferred(content -> content.storedValues.clear(), "old");
        verifyDeferred(content -> {
            content.storedValues.add("added");
            content.deferredText = "new";
        }, "new", "added", "saved");
        verifyDeferred(content -> {
            content.deferredText = "new";
            content.setStoredValues(new ArrayList<>(List.of("other")));
            content.storedValues.add("added");
        }, "new", "added", "other");
    }

    private void verifyDeferred(Consumer<DeferredText> change, String text, String... values) {
        verifyDeferred(wrappedEmf, new Wrapped(), owner -> owner.wrapper.content, change, text, values);
        verifyDeferred(deferredEmf, new DeferredOwner(), owner -> owner.content, change, text, values);
    }

    private <T> void verifyDeferred(EntityManagerFactory emf, T created, Function<T, DeferredText> getter, Consumer<DeferredText> change,
            String text, String... values) {
        @SuppressWarnings("unchecked")
        Class<T> type = (Class<T>) created.getClass();
        for (boolean isCached : List.of(true, false)) {
            for (boolean isFlushed : List.of(true, false)) {
                deleteAll();
                inTransaction(emf, em -> em.merge(created));
                if (!isCached) {
                    emf.getCache().evictAll();
                }
                inTransaction(emf, em -> {
                    DeferredText content = getter.apply(em.find(type, 1L));
                    if (isFlushed) {
                        content.deferredText = "flushed";
                        em.flush();
                        content.deferredText = "old";
                    }
                    change.accept(content);
                });
                // The first time from the cache.
                for (String source : List.of("cache", "database")) {
                    inTransaction(emf, em -> {
                        DeferredText content = getter.apply(em.find(type, 1L));
                        assertEquals(source, text, content.deferredText);
                        assertEquals(source, List.of(values), content.storedValues.stream().sorted().toList());
                    });
                    emf.getCache().evictAll();
                }
            }
        }
    }

    @Test
    public void testChangeCollectionOfDeferredEmbeddableAfterFlushAndWrapIt() {
        create(wrappedEmf, new Wrapped());
        inTransaction(wrappedEmf, em -> {
            Wrapped wrapped = em.find(Wrapped.class, 1L);
            wrapped.wrapper.content.storedValues.add("first");
            em.flush();
            wrapped.wrapper.content.storedValues.add("second");
            wrapped.wrap(wrapped.wrapper.content);
        });
        wrappedEmf.getCache().evictAll();
        inTransaction(wrappedEmf, em -> assertEquals(List.of("first", "saved", "second"),
                em.find(Wrapped.class, 1L).wrapper.content.storedValues.stream().sorted().toList()));
    }

    /** What was replaced before a commit or a flush says nothing about the database afterwards. */
    @Test
    public void testReplaceCollectionAgainAndWrapDeferredEmbeddable() {
        for (boolean isWrappedFirst : List.of(true, false)) {
            verifyReplacedAgain(isWrappedFirst);
        }
    }

    private void verifyReplacedAgain(boolean isWrappedFirst) {
        for (boolean isCommitted : List.of(true, false)) {
            for (List<String> second : List.of(List.of("saved"), List.of("added"), List.of("third"))) {
                create(wrappedEmf, new Wrapped());
                try (EntityManager em = wrappedEmf.createEntityManager()) {
                    em.getTransaction().begin();
                    Wrapped wrapped = em.find(Wrapped.class, 1L);
                    wrapped.wrapper.content.setStoredValues(new ArrayList<>(List.of("added")));
                    if (isWrappedFirst) {
                        wrapped.wrap(wrapped.wrapper.content);
                    }
                    if (isCommitted) {
                        em.getTransaction().commit();
                        em.getTransaction().begin();
                    } else {
                        em.flush();
                    }
                    wrapped.wrapper.content.setStoredValues(new ArrayList<>(second));
                    wrapped.wrap(wrapped.wrapper.content);
                    em.getTransaction().commit();
                }
                wrappedEmf.getCache().evictAll();
                inTransaction(wrappedEmf, em -> assertEquals("committed " + isCommitted,
                        second, new ArrayList<>(em.find(Wrapped.class, 1L).wrapper.content.storedValues)));
            }
        }
    }

    /**
     * The mapping declares the parent class of the value. The box reports only that something has changed, so the shape
     * and its embeddable have to report to it.
     */
    @Test
    public void testChangeEmbeddableOfEmbeddableSubclass() {
        assumeTrue(new BoxOwner() instanceof PersistenceWeaved);
        deleteAll();
        inTransaction(trackedShapeEmf, em -> em.persist(new BoxOwner()));
        for (String label : List.of("cached", "read")) {
            if (label.equals("read")) {
                trackedShapeEmf.getCache().evictAll();
            }
            inTransaction(trackedShapeEmf, em -> ((NamedShape) em.find(BoxOwner.class, 1L).box.shape).details.setLabel(label));
            trackedShapeEmf.getCache().evictAll();
            inTransaction(trackedShapeEmf, em -> assertEquals(label, ((NamedShape) em.find(BoxOwner.class, 1L).box.shape).details.label));
        }
    }

    @Test
    public void testMergeEmbeddableAndChangeCollection() {
        for (EntityManagerFactory emf : List.of(taggedEmf, deferredTaggedEmf)) {
            for (Supplier<Tagged> type : List.<Supplier<Tagged>>of(Tagged::new, UntrackedTagged::new)) {
                create(emf, TaggedOwner.of(Tagged.of(type.get(), "saved")));
                inTransaction(emf, em -> em.merge(TaggedOwner.of(Tagged.of(type.get(), "merged", "saved"))));
                verifyTags(emf, "merged", "saved");
                inTransaction(emf, em -> em.merge(TaggedOwner.of(Tagged.of(type.get(), "merged"))).box.tagged.addTag("added"));
                verifyTags(emf, "added", "merged");
            }
        }
    }

    private static void verifyTags(EntityManagerFactory emf, String... tags) {
        emf.getCache().evictAll();
        inTransaction(emf, em -> assertEquals(List.of(tags), em.find(TaggedOwner.class, 1L).box.tagged.tags.stream().sorted().toList()));
    }

    /** In between there is an embeddable without the collection. */
    @Test
    public void testSetEmbeddableSubclassAgain() {
        deleteAll();
        inTransaction(taggedEmf, em -> {
            Item item = new Item("a");
            em.persist(item);
            MarkedTagged marked = new MarkedTagged();
            marked.marks.add(item);
            em.persist(TaggedOwner.of(marked));
        });
        inTransaction(taggedEmf, em -> assertEquals(1, em.createQuery("SELECT m FROM EmbColMark m", Mark.class).getResultList().size()));
        inTransaction(taggedEmf, em -> {
            TaggedOwner owner = em.find(TaggedOwner.class, 1L);
            owner.setBox(TaggedBox.of(new Tagged()));
            owner.box.setTagged(new MarkedTagged());
        });
        inTransaction(taggedEmf, em -> assertEquals(List.of(), em.createQuery("SELECT m FROM EmbColMark m", Mark.class).getResultList()));
    }

    @Test
    public void testChangeMutableValueOfUntrackedEmbeddable() {
        create(datedEmf, new DatedOwner());
        inTransaction(datedEmf, em -> {
            Dated dated = em.find(DatedOwner.class, 1L).box.dated;
            dated.date.setTime(1000);
            dated.setLabel("new");
        });
        datedEmf.getCache().evictAll();
        inTransaction(datedEmf, em -> assertEquals(1000, em.find(DatedOwner.class, 1L).box.dated.date.getTime()));
    }

    /** The lists of the records move to the other entity, also if nothing has loaded them. */
    @Test
    public void testSwapHoldersWithDifferentRecords() {
        for (boolean isLoaded : List.of(true, false)) {
            create(codedEmf, new Coded());
            inTransaction(codedEmf, em -> em.persist(new Coded(2)));
            inTransaction(codedEmf, em -> em.find(Coded.class, 1L).getHolder().setCodes(Codes.of("c", "d")));
            codedEmf.getCache().evictAll();
            inTransaction(codedEmf, em -> {
                Coded first = em.find(Coded.class, 1L);
                Coded second = em.find(Coded.class, 2L);
                if (isLoaded) {
                    assertEquals("c[c, d]c[c, d]", first.getHolder().toString());
                    assertEquals("a[a, b]a[a, b]", second.getHolder().toString());
                }
                CodesHolder previous = first.getHolder();
                first.setHolder(second.getHolder());
                second.setHolder(previous);
            });
            codedEmf.getCache().evictAll();
            inTransaction(codedEmf, em -> {
                assertEquals("loaded " + isLoaded, "a[a, b]a[a, b]", em.find(Coded.class, 1L).getHolder().toString());
                assertEquals("loaded " + isLoaded, "c[c, d]c[c, d]", em.find(Coded.class, 2L).getHolder().toString());
            });
        }
    }

    /** The original outer embeddable has the changed nested one, too. */
    @Test
    public void testReplaceOuterEmbeddableTwiceAndChangeNestedOne() {
        create(nestedEmf, new Nested());
        nestedEmf.getCache().evictAll();
        inTransaction(nestedEmf, em -> {
            Nested nested = em.find(Nested.class, 1L);
            Inner inner = nested.getInner();
            nested.setInner(inner);
            inner.setText("changed");
            Inner copy = Inner.sharing(inner);
            copy.setText("changed");
            nested.setInner(copy);
        });
        nestedEmf.getCache().evictAll();
        inTransaction(nestedEmf, em -> assertEquals("changed", em.find(Nested.class, 1L).getInner().text));
    }

    private static Inner innerWithList(List<String> list) {
        Inner inner = new Inner();
        inner.list = list;
        return inner;
    }

    @Test
    public void testSetPreviousEmbeddableWithRecordAgain() {
        verifyCoded((first, second) -> {
            CodesHolder previous = first.getHolder();
            first.setHolder(CodesHolder.of("c"));
            first.setHolder(previous);
        }, "a[a, b]a[a, b]", "a[a, b]a[a, b]");
        verifyCoded((first, second) -> {
            CodesHolder previous = first.getHolder();
            first.setHolder(null);
            first.setHolder(previous);
        }, "a[a, b]a[a, b]", "a[a, b]a[a, b]");
        verifyCoded((first, second) -> {
            first.setHolder(CodesHolder.of("c"));
            first.setHolder(CodesHolder.of("b", "d"));
        }, "b[b, d]b[b, d]", "a[a, b]a[a, b]");
    }

    /** The database still has the original record while the holder has none. */
    @Test
    public void testSetHolderWithoutRecordAndNewOne() {
        for (Consumer<Coded> withoutRecord : List.<Consumer<Coded>>of(
                coded -> coded.setHolder(new CodesHolder()),
                coded -> coded.getHolder().setCodes(null))) {
            verifyCoded((first, second) -> {
                withoutRecord.accept(first);
                first.setHolder(CodesHolder.of("c"));
            }, "c[c]c[c]", "a[a, b]a[a, b]");
            verifyCoded((first, second) -> {
                withoutRecord.accept(first);
                first.setHolder(CodesHolder.of("a", "b"));
            }, "a[a, b]a[a, b]", "a[a, b]a[a, b]");
        }
    }

    /** The database has null, but a new object has the same value as the replacement. */
    @Test
    public void testReplaceEmbeddableWithoutRecord() {
        Coded created = new Coded();
        created.setFee(Fee.withoutAmount());
        create(codedEmf, created);
        inTransaction(codedEmf, em -> em.find(Coded.class, 1L).setFee(new Fee()));
        codedEmf.getCache().evictAll();
        inTransaction(codedEmf, em -> assertEquals(new Amount("10"), em.find(Coded.class, 1L).fee.getAmount()));
    }

    /** An immutable value can be in several embeddables. */
    @Test
    public void testShareRecord() {
        verifyAmounts((em, first, second) -> {
            // The price of the first entity was null.
            first.setPrice(Price.of(second.getPrice().getAmount()));
            second.setPrice(Price.of(second.getPrice().getAmount()));
        }, "20", "20");
        verifyAmounts((em, first, second) -> {
            first.setPrice(Price.of(new Amount("10")));
            em.flush();
            Amount amount = new Amount("30");
            first.getPrice().setAmount(amount);
            second.getPrice().setAmount(amount);
            em.refresh(second);
        }, "30", "20");
    }

    private interface AmountChange {
        void accept(EntityManager em, Coded first, Coded second);
    }

    private void verifyAmounts(AmountChange change, String... expected) {
        create(codedEmf, new Coded());
        inTransaction(codedEmf, em -> {
            Coded second = new Coded(2);
            second.setPrice(Price.of(new Amount("20")));
            em.persist(second);
        });
        inTransaction(codedEmf, em -> change.accept(em, em.find(Coded.class, 1L), em.find(Coded.class, 2L)));
        codedEmf.getCache().evictAll();
        inTransaction(codedEmf, em -> {
            for (int i = 0; i < 2; i++) {
                assertEquals(new Amount(expected[i]), em.find(Coded.class, i + 1L).getPrice().getAmount());
            }
        });
    }

    /** The first flush does not change the list. The second one has to add the value to the shared cache, too. */
    @Test
    public void testReplaceOrderedListAfterFlush() {
        Inner expected = Inner.of("a", "b");
        expected.ordered.add("c");
        verifyOwner((em, owner) -> {
            for (List<String> values : List.of(List.of("a", "b"), List.of("a", "b", "c"))) {
                Inner replacement = Inner.sharing(owner.getInner());
                replacement.ordered = new ArrayList<>(values);
                owner.setInner(replacement);
                em.flush();
            }
        }, expected);
    }

    /** The cache of another server has to get the elements that both embeddables have, and items that are new after a flush. */
    @Test
    public void testOtherServer() {
        ServerSession session = directEmf.unwrap(ServerSession.class);
        AbstractSession otherSession = otherServerEmf.unwrap(ServerSession.class);
        createTwo();
        otherServerEmf.getCache().evictAll();
        inTransaction(otherServerEmf, em -> List.of(1L, 2L).forEach(id -> em.find(Direct.class, id).getInner().toString()));
        CommandManager previousManager = session.getCommandManager();
        Map<ClassDescriptor, Integer> previousTypes = new HashMap<>();
        for (ClassDescriptor descriptor : session.getDescriptors().values()) {
            previousTypes.put(descriptor, descriptor.getCacheSynchronizationType());
            descriptor.setCacheSynchronizationType(ClassDescriptor.SEND_OBJECT_CHANGES);
        }
        session.setCommandManager(sendTo(otherSession));
        session.setShouldPropagateChanges(true);
        try {
            swap(1);
            inTransaction(directEmf, em -> {
                Direct first = em.find(Direct.class, 1L);
                first.setOwn(new HashMap<>(Map.of("a", "a")));
                em.flush();
                first.getInner().add("f");
            });
        } finally {
            session.setShouldPropagateChanges(false);
            session.setCommandManager(previousManager);
            previousTypes.forEach(ClassDescriptor::setCacheSynchronizationType);
        }
        inTransaction(otherServerEmf, em -> {
            assertEquals("changed [b, c, e, f][b, c, e, f][b, c, e, f]{b=b, c=c, e=e, f=f}[b, c, e, f]", em.find(Direct.class, 1L).getInner().toString());
            assertEquals("text [a, b, d][a, b, d][a, b, d]{a=a, b=b, d=d}[a, b, d]", em.find(Direct.class, 2L).getInner().toString());
        });
    }

    /** Runs each command in the other session, after it was serialized. */
    private static CommandManager sendTo(AbstractSession otherSession) {
        return (CommandManager) Proxy.newProxyInstance(CommandManager.class.getClassLoader(), new Class<?>[] {CommandManager.class}, (proxy, method, arguments) -> {
            if (method.getName().equals("propagateCommand")) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                    out.writeObject(arguments[0]);
                }
                try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                    ((Command) in.readObject()).executeWithSession(otherSession);
                }
            }
            return null;
        });
    }

    private void createTwo() {
        // Without weaving, a swap is sometimes not detected.
        assumeTrue(new Direct() instanceof PersistenceWeaved);
        deleteAll();
        inTransaction(directEmf, em -> {
            Direct first = new Direct(1);
            Direct second = new Direct(2);
            em.persist(first);
            em.persist(second);
            for (String value : List.of("a", "b")) {
                first.getInner().add(value);
            }
            em.flush();
            for (String value : List.of("b", "c")) {
                second.getInner().addValue(value, em.find(Item.class, value));
            }
        });
    }

    /** Swaps the embeddables of both entities, and then changes them. */
    private void swap(int count) {
        inTransaction(directEmf, em -> {
            Direct first = em.find(Direct.class, 1L);
            Direct second = em.find(Direct.class, 2L);
            for (int i = 0; i < count; i++) {
                Inner previous = first.getInner();
                first.setInner(second.getInner());
                second.setInner(previous);
            }
            first.getInner().add("e");
            first.getInner().setText("changed");
            second.getInner().add("d");
        });
    }

    private void verifySwap(int count, String expectedFirst, String expectedSecond) {
        for (boolean cached : List.of(true, false)) {
            createTwo();
            if (!cached) {
                directEmf.getCache().evictAll();
            }
            swap(count);
            for (String place : List.of("cache", "database")) {
                inTransaction(directEmf, em -> {
                    assertEquals(place, expectedFirst, em.find(Direct.class, 1L).getInner().toString());
                    assertEquals(place, expectedSecond, em.find(Direct.class, 2L).getInner().toString());
                });
                directEmf.getCache().evictAll();
            }
        }
    }

    private void verifyPair(BiConsumer<EntityManager, Pair> change, String expected) {
        Pair created = new Pair();
        created.getFirst().add("a");
        created.second.add("b");
        created.second.add("c");
        created.holder.getGroup().add("n");
        create(pairEmf, created);
        inTransaction(pairEmf, em -> change.accept(em, em.find(Pair.class, 1L)));
        inTransaction(pairEmf, em -> assertEquals("cache", expected, em.find(Pair.class, 1L).toString()));
        pairEmf.getCache().evictAll();
        inTransaction(pairEmf, em -> assertEquals("database", expected, em.find(Pair.class, 1L).toString()));
    }

    private void verifyCoded(BiConsumer<Coded, Coded> change, String... expected) {
        create(codedEmf, new Coded());
        inTransaction(codedEmf, em -> em.persist(new Coded(2)));
        inTransaction(codedEmf, em -> change.accept(em.find(Coded.class, 1L), em.find(Coded.class, 2L)));
        for (String place : List.of("cache", "database")) {
            inTransaction(codedEmf, em -> {
                for (int i = 0; i < 2; i++) {
                    Coded coded = em.find(Coded.class, i + 1L);
                    assertEquals(place, expected[i], coded.getHolder().toString());
                }
            });
            codedEmf.getCache().evictAll();
        }
        inTransaction(codedEmf, em -> {
            for (String attribute : List.of("codeValues", "more.moreValues")) {
                List<?> rows = em.createQuery("SELECT e.id, v FROM EmbColCoded e JOIN e.holder.codes." + attribute + " v", Object[].class).getResultList().stream().map(List::of).toList();
                assertEquals("duplicate rows", new HashSet<>(rows).size(), rows.size());
            }
        });
    }

    private void verify(Consumer<Inner> change, String text, String... values) {
        verifyOwner((em, owner) -> change.accept(owner.getInner()), text, values);
    }

    private void verifyOwner(BiConsumer<EntityManager, Owner> change, String text, String... values) {
        Inner inner = Inner.of(values);
        inner.setText(text);
        verifyOwner(change, inner);
    }

    private void verifyOwner(BiConsumer<EntityManager, Owner> change, Inner expected) {
        verify(directEmf, Direct::new, change, expected.toString());
        verify(nestedEmf, Nested::new, change, expected.toString());
    }

    /** Changes an entity from the cache, one from the database and one that was persisted in the same transaction. */
    private <T extends Owner> void verify(EntityManagerFactory emf, Supplier<T> constructor,
            BiConsumer<EntityManager, Owner> change, String expected) {
        Class<?> type = constructor.get().getClass();
        for (String state : List.of("cached", "read", "persisted")) {
            T created = constructor.get();
            created.getInner().add("a");
            created.getInner().add("b");
            if (state.equals("persisted")) {
                deleteAll();
                inTransaction(emf, em -> {
                    em.persist(created);
                    em.flush();
                    change.accept(em, created);
                });
            } else {
                create(emf, created);
                if (state.equals("read")) {
                    emf.getCache().evictAll();
                }
                inTransaction(emf, em -> change.accept(em, (Owner) em.find(type, 1L)));
            }
            String message = type.getSimpleName() + ", " + state;
            inTransaction(emf, em -> assertEquals(message + ", cache", expected, ((Owner) em.find(type, 1L)).getInner().toString()));
            emf.getCache().evictAll();
            inTransaction(emf, em -> assertEquals(message + ", database", expected, ((Owner) em.find(type, 1L)).getInner().toString()));
        }
    }

    private void create(EntityManagerFactory emf, Object entity) {
        deleteAll();
        inTransaction(emf, em -> em.persist(entity));
    }

    /** All owners use the same items. */
    @After
    public void deleteAll() {
        delete(directEmf, "EmbColDirect");
        delete(nestedEmf, "EmbColNested");
        delete(pairEmf, "EmbColPair");
        delete(codedEmf, "EmbColCoded");
        delete(mixedEmf, "EmbColMixed");
        delete(objectEmf, "EmbColObject");
        delete(shapeEmf, "EmbColShape");
        delete(trackedShapeEmf, "EmbColShape");
        delete(keyedEmf, "EmbColKeyed");
        delete(wrappedEmf, "EmbColWrapped");
        delete(deferredEmf, "EmbColDeferred");
        delete(taggedEmf, "EmbColTagged");
        delete(taggedEmf, "EmbColMark");
        delete(datedEmf, "EmbColDated");
        delete(shapeEmf, "EmbColBox");
        // A failed test can leave items without an owner.
        delete(directEmf, "EmbColItem");
    }

    private static void delete(EntityManagerFactory emf, String entity) {
        inTransaction(emf, em -> em.createQuery("SELECT e FROM " + entity + " e", Object.class).getResultList().forEach(em::remove));
    }

    private static void inTransaction(EntityManagerFactory emf, Consumer<EntityManager> action) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            action.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }
}
