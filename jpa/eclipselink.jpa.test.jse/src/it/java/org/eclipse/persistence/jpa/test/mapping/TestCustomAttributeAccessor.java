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

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Basic;
import jakarta.persistence.Cacheable;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.metamodel.ListAttribute;
import jakarta.persistence.metamodel.Metamodel;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.descriptors.InheritancePolicy;
import org.eclipse.persistence.descriptors.changetracking.AttributeChangeTrackingPolicy;
import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;
import org.eclipse.persistence.descriptors.changetracking.DeferredChangeDetectionPolicy;
import org.eclipse.persistence.dynamic.DynamicClassLoader;
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.internal.descriptors.InstanceVariableAttributeAccessor;
import org.eclipse.persistence.internal.descriptors.MethodAttributeAccessor;
import org.eclipse.persistence.internal.descriptors.PersistenceObject;
import org.eclipse.persistence.internal.descriptors.PersistenceObjectAttributeAccessor;
import org.eclipse.persistence.internal.descriptors.VirtualAttributeAccessor;
import org.eclipse.persistence.internal.dynamic.ValuesAccessor;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.dynamic.JPADynamicHelper;
import org.eclipse.persistence.jpa.dynamic.JPADynamicTypeBuilder;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.mappings.AttributeAccessor;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * A {@link DescriptorCustomizer} can set its own {@link AttributeAccessor}. The entities of this test are woven, and
 * weaving must not replace such an accessor. The accessors of this test add a prefix to the value in the database.
 */
@RunWith(EmfRunner.class)
public class TestCustomAttributeAccessor {

    private static final String PREFIX = "db:";

    /** The ids of an {@link Owner}, a {@link ChildOwner} and a {@link GrandchildOwner}. */
    private static final List<Long> IDS = List.of(1L, 3L, 5L);

    @Entity(name = "AccessorOwner")
    @Access(AccessType.FIELD)
    @Customizer(OwnerCustomizer.class)
    @Table(name = "CUST_ACC_OWNER")
    public static class Owner {
        @Id
        private long id;
        private String name;
        private String title;
        private String plain;
        private String property;
        @Basic(fetch = FetchType.LAZY)
        private String notes;
        @Embedded
        private Detail detail = new Detail();
        @ManyToOne(fetch = FetchType.LAZY)
        private Target lazy;
        @ManyToOne
        private Target eager;
        /** The custom accessor of the attribute property keeps the value here and not in its field. */
        @Transient
        private Map<String, String> properties = new HashMap<>();

        // Only access from within the entity is woven.
        void setName(String name) {
            this.name = name;
        }

        void setTitle(String title) {
            this.title = title;
        }

        String getNotes() {
            return notes;
        }

        void setNotes(String notes) {
            this.notes = notes;
        }

        void setDetailText(String text) {
            this.detail.setText(text);
        }

        Target getLazy() {
            return lazy;
        }

        void setLazy(Target lazy) {
            this.lazy = lazy;
        }
    }

    /** Has no own accessor, but inherits some. */
    @Entity(name = "AccessorChild")
    @Access(AccessType.FIELD)
    public static class ChildOwner extends Owner {
        private String extra;
    }

    @Entity(name = "AccessorGrandchildOwner")
    @Access(AccessType.FIELD)
    public static class GrandchildOwner extends ChildOwner {
        private String another;
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @Customizer(DetailCustomizer.class)
    public static class Detail {
        private String text;

        void setText(String text) {
            this.text = text;
        }
    }

    @Entity(name = "AccessorTarget")
    @Access(AccessType.FIELD)
    @Table(name = "CUST_ACC_TARGET")
    public static class Target {
        @Id
        private long id;
    }

    /** The entities of {@link #testChangeOfOtherEntities}. Each has one attribute with an own accessor. */
    public interface Changeable {
        void change(String value);
    }

    @Entity(name = "AccessorAttribute")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    @Customizer(TextFieldCustomizer.class)
    @Table(name = "CUST_ACC_ATTRIBUTE")
    public static class AttributeTracked implements Changeable {
        @Id
        private long id = 1;
        private String text;

        @Override
        public void change(String value) {
            this.text = value;
        }
    }

    @Entity(name = "AccessorAttributeDetail")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    @Table(name = "CUST_ACC_ATTRIBUTE_DETAIL")
    public static class AttributeTrackedDetail implements Changeable {
        @Id
        private long id = 1;
        @Embedded
        private Detail detail = new Detail();

        @Override
        public void change(String value) {
            detail.setText(value);
        }
    }

    @Entity(name = "AccessorObjectDetail")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.OBJECT)
    @Table(name = "CUST_ACC_OBJECT_DETAIL")
    public static class ObjectTrackedDetail implements Changeable {
        @Id
        private long id = 1;
        @Embedded
        private Detail detail = new Detail();

        @Override
        public void change(String value) {
            detail.setText(value);
        }
    }

    @Entity(name = "AccessorCollectionDetail")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    @Table(name = "CUST_ACC_COLLECTION_OWNER")
    public static class CollectionDetail implements Changeable {
        @Id
        private long id = 1;
        @ElementCollection
        @CollectionTable(name = "CUST_ACC_COLLECTION")
        private List<Detail> details = new ArrayList<>(List.of(new Detail()));

        @Override
        public void change(String value) {
            details.get(0).setText(value);
        }
    }

    /** Only a subclass of the embeddable has an own accessor. The annotations don't support that, but customizers do. */
    @Entity(name = "AccessorEmbeddedSubclass")
    @Access(AccessType.FIELD)
    @Table(name = "CUST_ACC_SUBCLASS")
    public static class EmbeddedSubclass {
        @Id
        private long id = 1;
        @Embedded
        private Base part = new SubDetail();

        void change(String value) {
            ((SubDetail) part).setText(value);
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @Customizer(BaseCustomizer.class)
    public static class Base {
        private String base;
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @Customizer(MiddleCustomizer.class)
    public static class Middle extends Base {
        private String middle;
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @Customizer(SubDetailCustomizer.class)
    public static class SubDetail extends Middle {
        private String text;

        void setText(String text) {
            this.text = text;
        }
    }

    @Entity(name = "AccessorPropertyAccess")
    @Access(AccessType.PROPERTY)
    @Customizer(PropertyAccessCustomizer.class)
    @Table(name = "CUST_ACC_PROPERTY")
    public static class PropertyAccess implements Changeable {
        private long id = 1;
        private String text;

        @Id
        public long getId() {
            return id;
        }

        public void setId(long id) {
            this.id = id;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }

        @Override
        public void change(String value) {
            setText(value);
        }
    }

    /** Has no own accessor. */
    @Entity(name = "AccessorPlainPropertyAccess")
    @Access(AccessType.PROPERTY)
    @Table(name = "CUST_ACC_PLAIN_PROPERTY")
    public static class PlainPropertyAccess {
        private long id;
        private String text;

        @Id
        public long getId() {
            return id;
        }

        public void setId(long id) {
            this.id = id;
        }

        public String getText() {
            return text;
        }

        public void setText(String text) {
            this.text = text;
        }
    }

    @Entity(name = "AccessorOwnPolicy")
    @Access(AccessType.FIELD)
    @Customizer(OwnPolicyCustomizer.class)
    @Table(name = "CUST_ACC_POLICY")
    public static class WithOwnPolicy implements Changeable {
        @Id
        private long id = 1;
        private String text;

        @Override
        public void change(String value) {
            this.text = value;
        }
    }

    @Entity(name = "AccessorVirtual")
    @Access(AccessType.FIELD)
    @Customizer(VirtualCustomizer.class)
    @Table(name = "CUST_ACC_VIRTUAL")
    public static class WithVirtualAttribute {
        @Id
        private long id;
        @Transient
        private Map<String, Object> values = new HashMap<>();

        public Object get(String name) {
            return values.get(name);
        }

        public Object set(String name, Object value) {
            return values.put(name, value);
        }
    }

    /** Configured as its own parent, which is an error. */
    @Entity(name = "AccessorOwnParent")
    @Access(AccessType.FIELD)
    @Customizer(OwnParentCustomizer.class)
    public static class OwnParent {
        @Id
        private long id;
    }

    /** Has no own accessor, but a child with one. */
    @Entity(name = "AccessorParent")
    @Access(AccessType.FIELD)
    @Table(name = "CUST_ACC_PARENT")
    public static class PlainParent {
        @Id
        private long id = 1;
        private String base;
        @Embedded
        private Part part = new Part();

        void setBase(String base) {
            this.base = base;
        }

        void changePart(String text) {
            this.part.setPartText(text);
        }

        void replacePart(String text) {
            this.part = new Part();
            this.part.setPartText(text);
        }
    }

    /** Like {@link PlainParent}, but its embeddable reports changes to an object change listener. */
    @Entity(name = "AccessorObjectParent")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.OBJECT)
    @Table(name = "CUST_ACC_OBJECT_PARENT")
    public static class ObjectTrackedParent {
        @Id
        private long id = 1;
        @Embedded
        private Part part = new Part();

        void changePart(String text) {
            this.part.setPartText(text);
        }

        void replacePart(String text) {
            this.part = new Part();
            this.part.setPartText(text);
        }
    }

    @Entity(name = "AccessorObjectChild")
    @Access(AccessType.FIELD)
    @Customizer(TextFieldCustomizer.class)
    public static class ChildOfObjectTracked extends ObjectTrackedParent {
        private String text;
    }

    /** Neither this class nor its owner has an own accessor. */
    @Embeddable
    @Access(AccessType.FIELD)
    public static class Part {
        private String partText;

        void setPartText(String partText) {
            this.partText = partText;
        }
    }

    @Entity(name = "AccessorOwnChild")
    @Access(AccessType.FIELD)
    @Customizer(TextFieldCustomizer.class)
    public static class ChildWithAccessor extends PlainParent {
        private String text;

        void setText(String text) {
            this.text = text;
        }
    }

    @Entity(name = "AccessorList")
    @Access(AccessType.FIELD)
    @Customizer(ListCustomizer.class)
    @Table(name = "CUST_ACC_LIST_OWNER")
    public static class ListOwner {
        @Id
        private long id = 1;
        @ElementCollection
        @CollectionTable(name = "CUST_ACC_LIST")
        @Column(name = "TAG")
        private List<String> tags = new ArrayList<>();
    }

    @Entity(name = "AccessorGrandchild")
    @Access(AccessType.FIELD)
    public static class Grandchild extends ChildWithAccessor {
        private String more;
    }

    /** Only the embeddable that this child adds has an own accessor. */
    @Entity(name = "AccessorDetailChild")
    @Access(AccessType.FIELD)
    public static class ChildWithDetail extends PlainParent {
        @Embedded
        private Detail detail = new Detail();
    }

    /** Read directly from the result set if the query asks for it. */
    @Entity(name = "AccessorOptimizedIsolated")
    @Access(AccessType.FIELD)
    @Cacheable(false)
    @Customizer(TextFieldCustomizer.class)
    @Table(name = "CUST_ACC_OPT_ISOLATED")
    public static class OptimizedIsolated {
        @Id
        private long id;
        private String text;
        private String plain;

        void setPlain(String plain) {
            this.plain = plain;
        }
    }

    /** Like {@link OptimizedIsolated}, but with a shared cache. */
    @Entity(name = "AccessorOptimizedShared")
    @Access(AccessType.FIELD)
    @Customizer(TextFieldCustomizer.class)
    @Table(name = "CUST_ACC_OPT_SHARED")
    public static class OptimizedShared {
        @Id
        private long id;
        private String text;
        private String plain;

        void setPlain(String plain) {
            this.plain = plain;
        }
    }

    /** No own accessor. The nested embeddables report their changes to object change listeners. */
    @Entity(name = "AccessorNestedOwner")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.OBJECT)
    @Table(name = "CUST_ACC_NESTED")
    public static class NestedOwner {
        @Id
        private long id = 1;
        @Embedded
        private Outer outer = new Outer();
    }

    @Embeddable
    @Access(AccessType.FIELD)
    public static class Outer {
        @Embedded
        private Part inner = new Part();
    }

    /** Implements change tracking itself, so weaving doesn't add it. */
    @Entity(name = "AccessorOwnTracker")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    @Customizer(TextFieldCustomizer.class)
    @Table(name = "CUST_ACC_TRACKER")
    public static class OwnTracker implements ChangeTracker {
        @Id
        private long id = 1;
        private String text;
        @Transient
        private PropertyChangeListener listener;

        void change(String value) {
            String old = this.text;
            this.text = value;
            if (listener != null) {
                listener.propertyChange(new PropertyChangeEvent(this, "text", old, value));
            }
        }

        @Override
        public PropertyChangeListener _persistence_getPropertyChangeListener() {
            return listener;
        }

        @Override
        public void _persistence_setPropertyChangeListener(PropertyChangeListener listener) {
            this.listener = listener;
        }
    }

    /** The embeddable with the accessor is configured to be compared. */
    @Entity(name = "AccessorComparedDetail")
    @Access(AccessType.FIELD)
    @Table(name = "CUST_ACC_COMPARED")
    public static class ComparedDetailOwner {
        @Id
        private long id = 1;
        @Embedded
        private ComparedDetail detail = new ComparedDetail();
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @Customizer(ComparedDetailCustomizer.class)
    public static class ComparedDetail {
        private String compared;

        void setCompared(String compared) {
            this.compared = compared;
        }
    }

    @Embeddable
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    @Customizer(TextFieldCustomizer.class)
    public static class DeferredDetail {
        private String text;

        void setText(String text) {
            this.text = text;
        }
    }

    @Entity(name = "AccessorAutoOwner")
    @Access(AccessType.FIELD)
    @Table(name = "CUST_ACC_AUTO_OWNER")
    public static class AutoOwner implements Changeable {
        @Id
        private long id = 1;
        @Embedded
        private DeferredDetail detail = new DeferredDetail();

        @Override
        public void change(String value) {
            detail.setText(value);
        }
    }

    @Entity(name = "AccessorAttributeOwner")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.ATTRIBUTE)
    @Table(name = "CUST_ACC_ATTRIBUTE_OWNER")
    public static class AttributeOwner implements Changeable {
        @Id
        private long id = 1;
        @Embedded
        private DeferredDetail detail = new DeferredDetail();

        @Override
        public void change(String value) {
            detail.setText(value);
        }
    }

    @Entity(name = "AccessorObjectOwner")
    @Access(AccessType.FIELD)
    @ChangeTracking(ChangeTrackingType.OBJECT)
    @Table(name = "CUST_ACC_OBJECT_OWNER")
    public static class ObjectOwner implements Changeable {
        @Id
        private long id = 1;
        @Embedded
        private DeferredDetail detail = new DeferredDetail();

        @Override
        public void change(String value) {
            detail.setText(value);
        }
    }

    /** Tracks its changes, but its child has an own accessor and is compared. */
    @Entity(name = "AccessorWeakParent")
    @Access(AccessType.FIELD)
    @Table(name = "CUST_ACC_WEAK")
    public static class WeakParent {
        @Id
        private long id = 1;
        private String base;

        void setBase(String base) {
            this.base = base;
        }
    }

    @Entity(name = "AccessorWeakChild")
    @Access(AccessType.FIELD)
    @Customizer(TextFieldCustomizer.class)
    public static class WeakChild extends WeakParent {
        private String text = "t";
    }

    public static class ComparedDetailCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            set(descriptor, "compared", new ComparedAccessor());
        }
    }

    public static class ComparedAccessor extends AttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return add(((ComparedDetail) object).compared);
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            ((ComparedDetail) object).compared = remove(value);
        }
    }

    public static class TextFieldCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            set(descriptor, "text", new PrefixFieldAccessor());
        }
    }

    public static class BaseCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            InheritancePolicy inheritance = descriptor.getInheritancePolicy();
            inheritance.setClassIndicatorFieldName("KIND");
            inheritance.addClassIndicator(Base.class, "B");
            inheritance.addClassIndicator(Middle.class, "M");
            inheritance.addClassIndicator(SubDetail.class, "S");
        }
    }

    public static class MiddleCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.getInheritancePolicy().setParentClass(Base.class);
        }
    }

    public static class SubDetailCustomizer extends TextFieldCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.getInheritancePolicy().setParentClass(Middle.class);
            super.customize(descriptor);
        }
    }

    public static class PropertyAccessCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            PrefixMethodAccessor accessor = new PrefixMethodAccessor();
            accessor.setGetMethodName("getText");
            accessor.setSetMethodName("setText");
            set(descriptor, "text", accessor);
        }
    }

    public static class OwnPolicyCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            set(descriptor, "text", new PrefixFieldAccessor());
            descriptor.setObjectChangePolicy(new OwnPolicy());
        }
    }

    public static class VirtualCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            VirtualAttributeAccessor accessor = new VirtualAttributeAccessor();
            accessor.setGetMethodName("get");
            accessor.setSetMethodName("set");
            accessor.setValueType(Object.class);
            descriptor.addDirectMapping("text", "TEXT");
            set(descriptor, "text", accessor);
        }
    }

    /** An application can extend the comparison. */
    public static class OwnPolicy extends DeferredChangeDetectionPolicy {
    }

    public static class OwnParentCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            descriptor.getInheritancePolicy().setParentClass(OwnParent.class);
        }
    }

    public static class NameAccessor extends AttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return add(((Owner) object).name);
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            ((Owner) object).name = remove(value);
        }
    }

    public static class TextAccessor extends AttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return add(((Detail) object).text);
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            ((Detail) object).text = remove(value);
        }
    }

    public static class PropertyAccessor extends AttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return ((Owner) object).properties.get(getAttributeName());
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            ((Owner) object).properties.put(getAttributeName(), (String) value);
        }
    }

    public static class PrefixFieldAccessor extends InstanceVariableAttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return add((String) super.getAttributeValueFromObject(object));
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            super.setAttributeValueInObject(object, remove(value));
        }
    }

    public static class PrefixMethodAccessor extends MethodAttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return add((String) super.getAttributeValueFromObject(object));
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            super.setAttributeValueInObject(object, remove(value));
        }
    }

    public static class LazyAccessor extends AttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return ((Owner) object).lazy;
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            ((Owner) object).lazy = (Target) value;
        }
    }

    public static class EagerAccessor extends AttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return ((Owner) object).eager;
        }

        @Override
        public void setAttributeValueInObject(Object object, Object value) {
            ((Owner) object).eager = (Target) value;
        }
    }

    public static class ListAccessor extends AttributeAccessor {
        @Override
        public Object getAttributeValueFromObject(Object object) {
            return ((ListOwner) object).tags;
        }

        @Override
        @SuppressWarnings("unchecked")
        public void setAttributeValueInObject(Object object, Object value) {
            ((ListOwner) object).tags = (List<String>) value;
        }
    }

    public static class ListCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            set(descriptor, "tags", new ListAccessor());
        }
    }

    public static class OwnerCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            set(descriptor, "name", new NameAccessor());
            set(descriptor, "title", new PrefixFieldAccessor());
            set(descriptor, "notes", new PrefixFieldAccessor());
            set(descriptor, "property", new PropertyAccessor());
            set(descriptor, "lazy", new LazyAccessor());
            set(descriptor, "eager", new EagerAccessor());
        }
    }

    public static class DetailCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            set(descriptor, "text", new TextAccessor());
        }
    }

    @Emf(name = "customAttributeAccessor", createTables = DDLGen.DROP_CREATE,
            classes = {Owner.class, ChildOwner.class, GrandchildOwner.class, Detail.class, Target.class,
                    AttributeTracked.class, AttributeTrackedDetail.class, ObjectTrackedDetail.class, CollectionDetail.class,
                    PlainParent.class, ChildWithAccessor.class, ObjectTrackedParent.class, ChildOfObjectTracked.class, ListOwner.class,
                    PropertyAccess.class, PlainPropertyAccess.class, WithOwnPolicy.class, Grandchild.class, ChildWithDetail.class,
                    WithVirtualAttribute.class, EmbeddedSubclass.class, Base.class, Middle.class, SubDetail.class,
                    OptimizedIsolated.class, OptimizedShared.class, NestedOwner.class, Outer.class, Part.class,
                    OwnTracker.class, ComparedDetailOwner.class, ComparedDetail.class, WeakParent.class, WeakChild.class,
                    DeferredDetail.class, AutoOwner.class, AttributeOwner.class, ObjectOwner.class})
    private EntityManagerFactory emf;

    @Before
    public void insert() {
        assertTrue("not woven", PersistenceObject.class.isAssignableFrom(Owner.class));
        assertTrue("not woven", List.of(ChildOwner.class.getInterfaces()).contains(PersistenceObject.class));
        assertTrue("not woven", PersistenceObject.class.isAssignableFrom(Detail.class));
        emf.runInTransaction(em -> {
            em.createQuery("delete from AccessorOwner").executeUpdate();
            em.createQuery("delete from AccessorTarget").executeUpdate();
        });
        emf.runInTransaction(em -> {
            Target target = new Target();
            target.id = 2;
            em.persist(target);
            persist(em, new Owner(), 1, target);
            persist(em, new ChildOwner(), 3, target);
            persist(em, new GrandchildOwner(), 5, target);
        });
    }

    private static void persist(EntityManager em, Owner owner, long id, Target target) {
        owner.id = id;
        owner.name = "n";
        owner.title = "t";
        owner.setNotes("l");
        owner.plain = "p";
        owner.properties.put("property", "q");
        owner.detail.text = "d";
        owner.setLazy(target);
        owner.eager = target;
        em.persist(owner);
    }

    @Test
    public void testAccessorIsKept() {
        ClassDescriptor descriptor = emf.unwrap(ServerSession.class).getDescriptor(Owner.class);
        assertSame(NameAccessor.class, accessor(descriptor, "name"));
        assertSame(PrefixFieldAccessor.class, accessor(descriptor, "title"));
        assertSame(PropertyAccessor.class, accessor(descriptor, "property"));
        assertSame(EagerAccessor.class, accessor(descriptor, "eager"));
        // Mappings without an own accessor still avoid reflection.
        assertSame(PersistenceObjectAttributeAccessor.class, accessor(descriptor, "plain"));
    }

    @Test
    public void testWriteAndRead() {
        for (long id : IDS) {
            assertEquals(PREFIX + "n", column("NAME", id));
            assertEquals(PREFIX + "t", column("TITLE", id));
            assertEquals(PREFIX + "l", column("NOTES", id));
            assertEquals("p", column("PLAIN", id));
            assertEquals("q", column("PROPERTY", id));
            assertEquals(PREFIX + "d", column("TEXT", id));
        }
        forget();
        // The second round reads from the shared cache.
        for (int i = 0; i < 2; i++) {
            for (long id : IDS) {
                try (EntityManager em = emf.createEntityManager()) {
                    Owner owner = em.find(Owner.class, id);
                    assertEquals("n", owner.name);
                    assertEquals("t", owner.title);
                    assertEquals("l", owner.getNotes());
                    assertEquals("p", owner.plain);
                    assertEquals("q", owner.properties.get("property"));
                    assertEquals("d", owner.detail.text);
                }
            }
        }
    }

    /** The woven change events have the value of the field and not the one of the accessor. */
    @Test
    public void testChange() {
        for (long id : IDS) {
            emf.runInTransaction(em -> {
                Owner owner = em.find(Owner.class, id);
                owner.setName("n2");
                owner.setTitle("t2");
                owner.setNotes("l2");
                owner.setDetailText("d2");
                owner.properties.put("property", "q2");
            });
            assertEquals(PREFIX + "n2", column("NAME", id));
            assertEquals(PREFIX + "t2", column("TITLE", id));
            assertEquals(PREFIX + "l2", column("NOTES", id));
            assertEquals(PREFIX + "d2", column("TEXT", id));
            assertEquals("q2", column("PROPERTY", id));
        }
    }

    /** Neither configured change tracking nor an accessor that only the embeddable has may write another value. */
    @Test
    public void testChangeOfOtherEntities() {
        assertChange(new AttributeTracked(), "CUST_ACC_ATTRIBUTE");
        assertChange(new AttributeTrackedDetail(), "CUST_ACC_ATTRIBUTE_DETAIL");
        assertChange(new ObjectTrackedDetail(), "CUST_ACC_OBJECT_DETAIL");
        assertChange(new CollectionDetail(), "CUST_ACC_COLLECTION");
        assertChange(new PropertyAccess(), "CUST_ACC_PROPERTY");
        assertChange(new WithOwnPolicy(), "CUST_ACC_POLICY");
    }

    /** The subclass with the accessor is not a direct one of the embeddable. An insert doesn't write its attributes. */
    @Test
    public void testChangeOfEmbeddedSubclass() {
        emf.runInTransaction(em -> em.persist(new EmbeddedSubclass()));
        try {
            emf.runInTransaction(em -> em.find(EmbeddedSubclass.class, 1L).change("t"));
            assertEquals(PREFIX + "t", single("select TEXT from CUST_ACC_SUBCLASS"));
        } finally {
            emf.runInTransaction(em -> em.remove(em.find(EmbeddedSubclass.class, 1L)));
        }
    }

    /** A policy of the application that already compares is not replaced. */
    @Test
    public void testOwnPolicyIsKept() {
        ClassDescriptor descriptor = emf.unwrap(ServerSession.class).getDescriptor(WithOwnPolicy.class);
        assertSame(OwnPolicy.class, descriptor.getObjectChangePolicy().getClass());
    }

    /** Dynamic entities have an accessor of EclipseLink, which doesn't prevent change tracking. */
    @Test
    public void testDynamicEntity() {
        Class<?> dynamicClass = new DynamicClassLoader(getClass().getClassLoader()).createDynamicClass("dynamic.AccessorDynamic");
        JPADynamicTypeBuilder builder = new JPADynamicTypeBuilder(dynamicClass, null, "CUST_ACC_DYNAMIC");
        builder.setPrimaryKeyFields("ID");
        builder.addDirectMapping("id", long.class, "ID");
        builder.addDirectMapping("text", String.class, "TEXT");
        new JPADynamicHelper(emf).addTypes(false, false, builder.getType());

        ClassDescriptor descriptor = emf.unwrap(ServerSession.class).getDescriptor(dynamicClass);
        assertSame(ValuesAccessor.class, accessor(descriptor, "text"));
        assertSame(AttributeChangeTrackingPolicy.class, descriptor.getObjectChangePolicy().getClass());
    }

    /** The same applies to virtual attributes. */
    @Test
    public void testVirtualAttribute() {
        ClassDescriptor descriptor = emf.unwrap(ServerSession.class).getDescriptor(WithVirtualAttribute.class);
        assertSame(VirtualAttributeAccessor.class, accessor(descriptor, "text"));
        assertSame(AttributeChangeTrackingPolicy.class, descriptor.getObjectChangePolicy().getClass());
    }

    /** Property access also uses an accessor of EclipseLink. */
    @Test
    public void testPlainPropertyAccess() {
        ClassDescriptor descriptor = emf.unwrap(ServerSession.class).getDescriptor(PlainPropertyAccess.class);
        assertSame(MethodAttributeAccessor.class, accessor(descriptor, "text"));
        assertSame(AttributeChangeTrackingPolicy.class, descriptor.getObjectChangePolicy().getClass());
    }

    /** The search for accessors of the parents must not hide the message about the wrong parent. */
    @Test
    public void testOwnParent() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("customAttributeAccessorOwnParent")
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .managedClass(OwnParent.class);
        for (String property : List.of(PersistenceUnitProperties.JDBC_DRIVER, PersistenceUnitProperties.JDBC_URL,
                PersistenceUnitProperties.JDBC_USER, PersistenceUnitProperties.JDBC_PASSWORD, PersistenceUnitProperties.TARGET_DATABASE)) {
            String value = System.getProperty(property);
            if (value != null) {
                configuration.property(property, value);
            }
        }
        Throwable failure = assertThrows(Throwable.class, () -> {
            try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
                factory.createEntityManager().close();
            }
        });
        assertTrue(failure.toString(), failure.toString().contains("EclipseLink-" + DescriptorException.PARENT_CLASS_IS_SELF));
    }

    /** A query that builds objects from the result set needs a copy to compare with. */
    @Test
    public void testResultSetOptimizedQueryOfIsolatedEntity() {
        OptimizedIsolated created = new OptimizedIsolated();
        created.id = 1;
        created.text = "t";
        created.plain = "p";
        emf.runInTransaction(em -> em.persist(created));
        try {
            emf.runInTransaction(em -> {
                OptimizedIsolated found = optimized(em, OptimizedIsolated.class, "AccessorOptimizedIsolated");
                assertEquals("t", found.text);
                assertEquals("p", found.plain);
                found.setPlain("p2");
            });
            assertEquals("p2", single("select PLAIN from CUST_ACC_OPT_ISOLATED"));
            assertEquals(PREFIX + "t", single("select TEXT from CUST_ACC_OPT_ISOLATED"));
        } finally {
            emf.runInTransaction(em -> em.createQuery("delete from AccessorOptimizedIsolated").executeUpdate());
        }
    }

    @Test
    public void testResultSetOptimizedQueryOfSharedEntity() {
        OptimizedShared created = new OptimizedShared();
        created.id = 1;
        created.text = "t";
        created.plain = "p";
        emf.runInTransaction(em -> em.persist(created));
        try {
            forget();
            // Reads from the database first and then from the shared cache.
            for (String expected : List.of("p", "p2")) {
                emf.runInTransaction(em -> {
                    OptimizedShared found = optimized(em, OptimizedShared.class, "AccessorOptimizedShared");
                    assertEquals("t", found.text);
                    assertEquals(expected, found.plain);
                    found.setPlain("p2");
                });
                assertEquals("p2", single("select PLAIN from CUST_ACC_OPT_SHARED"));
                assertEquals(PREFIX + "t", single("select TEXT from CUST_ACC_OPT_SHARED"));
            }
        } finally {
            emf.runInTransaction(em -> em.createQuery("delete from AccessorOptimizedShared").executeUpdate());
        }
    }

    private static <T> T optimized(EntityManager em, Class<T> type, String name) {
        TypedQuery<T> query = em.createQuery("select e from " + name + " e", type);
        ((ReadAllQuery) ((JpaQuery<?>) query).getDatabaseQuery()).setIsResultSetOptimizedQuery(true);
        return query.getResultList().get(0);
    }

    @Test
    public void testNestedEmbeddableWithObjectChangeTracking() {
        NestedOwner created = new NestedOwner();
        created.outer.inner.setPartText("a");
        emf.runInTransaction(em -> em.persist(created));
        try {
            String select = "select PARTTEXT from CUST_ACC_NESTED";
            forget();
            emf.runInTransaction(em -> em.find(NestedOwner.class, 1L).outer.inner.setPartText("b"));
            assertEquals("cold cache", "b", single(select));
            emf.runInTransaction(em -> em.find(NestedOwner.class, 1L).outer.inner.setPartText("c"));
            assertEquals("warm cache", "c", single(select));
        } finally {
            emf.runInTransaction(em -> em.remove(em.find(NestedOwner.class, 1L)));
        }
    }

    @Test
    public void testOwnChangeTracker() {
        OwnTracker created = new OwnTracker();
        created.text = "t";
        emf.runInTransaction(em -> em.persist(created));
        try {
            emf.runInTransaction(em -> em.find(OwnTracker.class, 1L).change("t2"));
            assertEquals(PREFIX + "t2", single("select TEXT from CUST_ACC_TRACKER"));
            forget();
            assertEquals("t2", emf.callInTransaction(em -> em.find(OwnTracker.class, 1L).text));
        } finally {
            emf.runInTransaction(em -> em.remove(em.find(OwnTracker.class, 1L)));
        }
    }

    @Test
    public void testEmbeddableConfiguredToBeCompared() {
        ComparedDetailOwner created = new ComparedDetailOwner();
        created.detail.compared = "a";
        emf.runInTransaction(em -> em.persist(created));
        try {
            emf.runInTransaction(em -> em.find(ComparedDetailOwner.class, 1L).detail.setCompared("b"));
            assertEquals(PREFIX + "b", single("select COMPARED from CUST_ACC_COMPARED"));
        } finally {
            emf.runInTransaction(em -> em.remove(em.find(ComparedDetailOwner.class, 1L)));
        }
    }

    @Test
    public void testDeferredDetailAutoOwner() {
        assertChange(new AutoOwner(), "CUST_ACC_AUTO_OWNER");
    }

    @Test
    public void testDeferredDetailAttributeOwner() {
        assertChange(new AttributeOwner(), "CUST_ACC_ATTRIBUTE_OWNER");
    }

    @Test
    public void testDeferredDetailObjectOwner() {
        assertChange(new ObjectOwner(), "CUST_ACC_OBJECT_OWNER");
    }

    /** A weak persistence context must not lose a compared child of a parent that tracks its changes. */
    @Test
    public void testWeakPersistenceContext() {
        emf.runInTransaction(em -> em.persist(new WeakChild()));
        try (EntityManager em = emf.createEntityManager(
                Map.of(EntityManagerProperties.PERSISTENCE_CONTEXT_REFERENCE_MODE, "WEAK"))) {
            // The second transaction uses the child which the context keeps from the first one.
            for (String value : List.of("b", "c")) {
                em.getTransaction().begin();
                WeakReference<Object> reference = changedChild(em, value);
                for (int i = 0; i < 10 && reference.get() != null; i++) {
                    System.gc();
                }
                em.getTransaction().commit();
                assertEquals(value, single("select BASE from CUST_ACC_WEAK"));
            }
        } finally {
            emf.runInTransaction(em -> em.createQuery("delete from AccessorWeakParent").executeUpdate());
        }
    }

    private static WeakReference<Object> changedChild(EntityManager em, String value) {
        WeakChild child = em.find(WeakChild.class, 1L);
        child.setBase(value);
        return new WeakReference<>(child);
    }

    private void assertChange(Changeable entity, String table) {
        Class<? extends Changeable> type = entity.getClass();
        String select = "select TEXT from " + table;
        entity.change("t");
        emf.runInTransaction(em -> em.persist(entity));
        try {
            assertEquals(type.getSimpleName(), PREFIX + "t", single(select));
            emf.runInTransaction(em -> em.find(type, 1L).change("t2"));
            assertEquals(type.getSimpleName(), PREFIX + "t2", single(select));
        } finally {
            emf.runInTransaction(em -> em.remove(em.find(type, 1L)));
        }
    }

    /** The inherited attributes have to be copied too, although the parent copies its objects in another way. */
    @Test
    public void testChildWithAccessor() {
        ChildWithAccessor created = new ChildWithAccessor();
        created.setBase("b");
        created.setText("t");
        emf.runInTransaction(em -> em.persist(created));
        try {
            emf.runInTransaction(em -> {
                ChildWithAccessor child = em.find(ChildWithAccessor.class, 1L);
                assertEquals(1, ((PlainParent) child).id);
                assertEquals("b", ((PlainParent) child).base);
                assertEquals("t", child.text);
                child.setBase("b2");
                child.setText("t2");
            });
            assertEquals("b2", single("select BASE from CUST_ACC_PARENT"));
            assertEquals(PREFIX + "t2", single("select TEXT from CUST_ACC_PARENT"));
        } finally {
            emf.runInTransaction(em -> em.createQuery("delete from AccessorParent").executeUpdate());
        }
    }

    /** The parent tracks the changes of its embeddable, but the child compares. */
    @Test
    public void testInheritedEmbeddable() {
        assertInheritedEmbeddable(new ChildWithAccessor());
    }

    @Test
    public void testInheritedEmbeddableOfGrandchild() {
        assertInheritedEmbeddable(new Grandchild());
    }

    @Test
    public void testInheritedEmbeddableOfChildWithDetail() {
        assertInheritedEmbeddable(new ChildWithDetail());
    }

    private void assertInheritedEmbeddable(PlainParent created) {
        Class<? extends PlainParent> type = created.getClass();
        created.changePart("a");
        emf.runInTransaction(em -> {
            em.persist(created);
            em.flush();
            created.changePart("b");
        });
        try {
            checkPart(type, "b");
            emf.runInTransaction(em -> em.find(type, 1L).replacePart("c"));
            checkPart(type, "c");
            emf.runInTransaction(em -> em.find(type, 1L).changePart("d"));
            checkPart(type, "d");
        } finally {
            emf.runInTransaction(em -> em.createQuery("delete from AccessorParent").executeUpdate());
        }
    }

    /** The embeddable of an object without a change listener can't report its changes to one. */
    @Test
    public void testInheritedEmbeddableOfObjectTrackedParent() {
        ChildOfObjectTracked created = new ChildOfObjectTracked();
        created.changePart("a");
        String select = "select PARTTEXT from CUST_ACC_OBJECT_PARENT";
        emf.runInTransaction(em -> em.persist(created));
        try {
            emf.runInTransaction(em -> em.find(ChildOfObjectTracked.class, 1L).changePart("b"));
            assertEquals("changed", "b", single(select));
            emf.runInTransaction(em -> em.find(ChildOfObjectTracked.class, 1L).replacePart("c"));
            assertEquals("replaced", "c", single(select));
            ChildOfObjectTracked detached = emf.callInTransaction(em -> em.find(ChildOfObjectTracked.class, 1L));
            detached.changePart("d");
            emf.runInTransaction(em -> em.merge(detached));
            assertEquals("merged", "d", single(select));
            detached.replacePart("e");
            emf.runInTransaction(em -> em.merge(detached));
            assertEquals("merged a new one", "e", single(select));
        } finally {
            emf.runInTransaction(em -> em.createQuery("delete from AccessorObjectParent").executeUpdate());
        }
    }

    private void checkPart(Class<? extends PlainParent> type, String expected) {
        assertEquals("database", expected, single("select PARTTEXT from CUST_ACC_PARENT"));
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("shared cache", expected, ((PlainParent) em.find(type, 1L)).part.partText);
        }
    }

    /** A woven lazy relationship always uses the woven value holder, an own accessor has no effect there. */
    @Test
    public void testRelationships() {
        forget();
        for (long id : IDS) {
            try (EntityManager em = emf.createEntityManager()) {
                Owner owner = em.find(Owner.class, id);
                Target target = em.find(Target.class, 2L);
                assertSame(target, owner.getLazy());
                assertSame(target, owner.eager);
            }
        }
    }

    /** An accessor of a list has to work with the metamodel and with entity graphs too. */
    @Test
    public void testList() throws Exception {
        assertSame(ListAccessor.class, accessor(emf.unwrap(ServerSession.class).getDescriptor(ListOwner.class), "tags"));
        Metamodel metamodel = emf.getMetamodel();
        assertEquals(Owner.class.getDeclaredField("name"), metamodel.entity(Owner.class).getAttribute("name").getJavaMember());
        ListAttribute<? super ListOwner, String> tags = metamodel.entity(ListOwner.class).getList("tags", String.class);
        assertEquals(ListOwner.class.getDeclaredField("tags"), tags.getJavaMember());

        ListOwner created = new ListOwner();
        created.tags.add("a");
        emf.runInTransaction(em -> em.persist(created));
        try {
            emf.runInTransaction(em -> em.find(ListOwner.class, 1L).tags.add("b"));
            forget();
            try (EntityManager em = emf.createEntityManager()) {
                EntityGraph<ListOwner> graph = em.createEntityGraph(ListOwner.class);
                graph.addAttributeNodes("tags");
                ListOwner found = em.find(ListOwner.class, 1L, Map.of("jakarta.persistence.loadgraph", graph));
                assertEquals(List.of("a", "b"), found.tags.stream().sorted().toList());
            }
        } finally {
            emf.runInTransaction(em -> em.remove(em.find(ListOwner.class, 1L)));
        }
    }

    /** The accessor can keep the value outside of the fields of the entity, so a copy of the fields isn't enough. */
    @Test
    public void testCopyDoesNotShareState() {
        for (long id : IDS) {
            try (EntityManager em = emf.createEntityManager()) {
                em.find(Owner.class, id).properties.put("property", "not saved");
            }
            try (EntityManager em = emf.createEntityManager()) {
                assertEquals("q", em.find(Owner.class, id).properties.get("property"));
            }
        }
    }

    private static void set(ClassDescriptor descriptor, String attribute, AttributeAccessor accessor) {
        accessor.setAttributeName(attribute);
        descriptor.getMappingForAttributeName(attribute).setAttributeAccessor(accessor);
    }

    private static Class<?> accessor(ClassDescriptor descriptor, String attribute) {
        return descriptor.getMappingForAttributeName(attribute).getAttributeAccessor().getClass();
    }

    private static String add(String value) {
        return value == null ? null : PREFIX + value;
    }

    private static String remove(Object value) {
        return value == null ? null : ((String) value).substring(PREFIX.length());
    }

    private Object column(String column, long id) {
        return single("select " + column + " from CUST_ACC_OWNER where ID = " + id);
    }

    private Object single(String sql) {
        return emf.callInTransaction(em -> em.createNativeQuery(sql).getSingleResult());
    }

    private void forget() {
        emf.unwrap(ServerSession.class).getIdentityMapAccessor().initializeAllIdentityMaps();
    }
}
