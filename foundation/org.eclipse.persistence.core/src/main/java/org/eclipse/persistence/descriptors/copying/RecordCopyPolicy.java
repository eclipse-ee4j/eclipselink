/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2024, 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.descriptors.copying;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.indirection.IndirectContainer;
import org.eclipse.persistence.internal.descriptors.ObjectBuilder;
import org.eclipse.persistence.internal.descriptors.UnmappedComponentAccessor;
import org.eclipse.persistence.internal.queries.ContainerPolicy;
import org.eclipse.persistence.internal.queries.MappedKeyMapContainerPolicy;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.CollectionMapping;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.mappings.ObjectReferenceMapping;
import org.eclipse.persistence.mappings.OneToManyMapping;
import org.eclipse.persistence.mappings.foundation.AbstractDirectMapping;
import org.eclipse.persistence.sessions.Session;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;

/**
 * <p><b>Purpose</b>: This is the copy policy for {@code java.lang.Record}.
 * <p>
 * It creates a copy by creating a new instance. As {@code java.lang.Record} is immutable
 * all cloned attributes must be collected and passed to the constructor.
 * <p>
 * Relationship attributes ({@code @ManyToOne}/{@code @OneToOne}/{@code @OneToMany}/{@code @ManyToMany})
 * register a UnitOfWork working copy only when the target already exists. A shared-cache original
 * left in the clone is re-inserted on {@code persist()} (EclipseLink issue #2929). A new target is
 * left as the application instance: cascade persist registers that instance, and a missing cascade
 * does not insert a copy.
 * <p>
 * Mutable direct components ({@code eclipselink.temporal.mutable}, mutable converters) are copied
 * through the mapping as well. A by-reference copy would share one {@code Date} across persistence
 * contexts and the shared cache, so an in-place edit would be visible everywhere, survive rollback,
 * and be invisible to change detection.
 * A unit-of-work copy also copies {@code byte[]} and {@code char[]} values, and clones a class
 * embeddable nested in the record. A partial fetch leaves those components out of the row, so the
 * record is rebuilt from the shared cache. Sharing the array or the embeddable lets one persistence
 * context see the other's uncommitted edit.
 */
public class RecordCopyPolicy extends AbstractCopyPolicy {

    private static final long serialVersionUID = -2974884101866255026L;

    public RecordCopyPolicy() {
        super();
    }

    @Override
    public Object buildClone(Object domainObject, Session session) throws DescriptorException {
        return cloneRecord((Record) domainObject, session, false);
    }

    /**
     * Clone a new record for {@code persist()}. Collection components become managed containers
     * (so {@code Collections.emptyList()} can be mutated), but element identity is preserved.
     * Cascade persist then registers the application instances. Without cascade, those instances
     * stay transient and flush fails instead of inserting a clone (Jakarta Persistence 3.2 §3.3.4).
     */
    public Object buildClonePreservingReferences(Object domainObject, Session session) throws DescriptorException {
        return cloneRecord((Record) domainObject, session, true);
    }

    @Override
    public boolean buildsNewInstance() {
        return true;
    }

    // Limited functionality: some complex nested objects should not be cloned.
    private <R extends Record> R cloneRecord(R template, Session session, boolean preserveReferences) {
        return cloneRecord(template, session, preserveReferences, null);
    }

    /**
     * @param nestedDescriptor when cloning a nested embeddable record, the
     *        AggregateObjectMapping's initialized (cloned) reference descriptor.
     *        {@code session.getDescriptor(nestedClass)} is the uninitialized template
     *        and would skip mutable temporal cloning.
     */
    private <R extends Record> R cloneRecord(R template, Session session, boolean preserveReferences,
            ClassDescriptor nestedDescriptor) {
        try {
            ArrayList<Class<?>> types = new ArrayList<>();
            ArrayList<Object> values = new ArrayList<>();
            ClassDescriptor descriptor = nestedDescriptor != null ? nestedDescriptor : descriptorFor(template, session);
            for (RecordComponent component : template.getClass().getRecordComponents()) {
                types.add(component.getType());
                DatabaseMapping mapping = descriptor != null
                        ? descriptor.getMappingForAttributeName(component.getName()) : null;
                Object value = UnmappedComponentAccessor.getAccessor(template.getClass(), component.getName(), mapping)
                        .getAttributeValueFromObject(template);
                if (value instanceof Record nested) {
                    ClassDescriptor childDescriptor = null;
                    if (mapping != null && mapping.isAggregateObjectMapping()) {
                        childDescriptor = mapping.getReferenceDescriptor();
                    }
                    value = cloneRecord(nested, session, preserveReferences, childDescriptor);
                } else if (mapping != null) {
                    value = preserveReferences
                            ? wrapCollection(value, mapping, session)
                            : cloneMappedValue(value, mapping, session);
                }
                values.add(value);
            }
            Constructor<? extends Record> canonical = template.getClass().getDeclaredConstructor(types.toArray(Class[]::new));
            canonical.trySetAccessible();
            @SuppressWarnings("unchecked")
            var result = (R) canonical.newInstance(values.toArray(Object[]::new));
            return result;
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Record clone failed: " + e, e);
        }
    }

    /**
     * Unit-of-work and shared-cache copies. Only existing relationship targets are registered.
     * Mutable direct values are copied through the mapping so persistence contexts do not share them.
     */
    private Object cloneMappedValue(Object value, DatabaseMapping mapping, Session session) {
        if (mapping instanceof ObjectReferenceMapping || mapping instanceof OneToManyMapping
                || mapping instanceof ManyToManyMapping) {
            if (session instanceof UnitOfWorkImpl unitOfWork) {
                return cloneRelationship(value, (ForeignReferenceMapping) mapping, unitOfWork);
            }
            if (mapping.isCollectionMapping() && session instanceof AbstractSession abstractSession
                    && (value == null || !(value instanceof IndirectContainer))) {
                // Shared-cache / non-UoW copies must not keep an immutable emptyList.
                return copyCollectionContainer(value, (CollectionMapping) mapping, abstractSession);
            }
            return value;
        }
        if (value != null && mapping.isAggregateObjectMapping() && session instanceof AbstractSession abstractSession) {
            return cloneClassEmbeddable(value, mapping, abstractSession);
        }
        if (mapping instanceof AbstractDirectMapping directMapping && session instanceof AbstractSession abstractSession) {
            Object cloned = directMapping.buildElementClone(value, null, null, null, abstractSession, false, false);
            if (cloned == value && session instanceof UnitOfWorkImpl) {
                Object copied = copyArray(value);
                if (copied != value) {
                    return copied;
                }
            }
            return cloned;
        }
        return value;
    }

    /**
     * A class embeddable stored in a record is not itself a record, so the canonical
     * constructor would otherwise keep the shared-cache instance. Relationship targets
     * use the same rule as a relationship declared on the record: an existing target
     * is registered, and a new target stays the application instance.
     */
    private Object cloneClassEmbeddable(Object value, DatabaseMapping mapping, AbstractSession session) {
        ClassDescriptor descriptor = mapping.getReferenceDescriptor();
        if (descriptor == null) {
            descriptor = session.getDescriptor(value);
        }
        if (descriptor == null || descriptor.getObjectBuilder() == null) {
            return value;
        }
        ObjectBuilder builder = descriptor.getObjectBuilder();
        Object clone = builder.instantiateWorkingCopyClone(value, session);
        if (clone == null || clone == value) {
            return value;
        }
        // A record's canonical constructor already set its final components.
        if (clone instanceof Record) {
            return clone;
        }
        for (DatabaseMapping attribute : descriptor.getMappings()) {
            Object attributeValue = attribute.getAttributeValueFromObject(value);
            attribute.setAttributeValueInObject(clone, cloneMappedValue(attributeValue, attribute, session));
        }
        return clone;
    }

    /**
     * {@code byte[]} is not mutable unless the mapping says so. A partial read still
     * has to hand each unit of work its own array.
     */
    private static Object copyArray(Object value) {
        if (value instanceof byte[] bytes) {
            return java.util.Arrays.copyOf(bytes, bytes.length);
        }
        if (value instanceof char[] chars) {
            return java.util.Arrays.copyOf(chars, chars.length);
        }
        return value;
    }

    /**
     * Register working copies for targets that already exist. New targets stay the instances
     * the application supplied, so cascade persist can see them and a missing cascade does not
     * insert a clone.
     */
    private Object cloneRelationship(Object value, ForeignReferenceMapping mapping, UnitOfWorkImpl unitOfWork) {
        if (mapping.isCollectionMapping()) {
            CollectionMapping collectionMapping = (CollectionMapping) mapping;
            if (value == null) {
                return collectionMapping.getContainerPolicy().containerInstance();
            }
            ContainerPolicy containerPolicy = collectionMapping.getContainerPolicy();
            Object container = containerPolicy.containerInstance(containerPolicy.sizeFor(value));
            // Mapped-key maps need key+value; clone embeddable keys per persistence context.
            for (Object iterator = containerPolicy.iteratorFor(value); containerPolicy.hasNext(iterator);) {
                Object element = containerPolicy.next(iterator, unitOfWork);
                Object key = containerPolicy.keyFromIterator(iterator);
                containerPolicy.addInto(cloneMapKey(key, containerPolicy, unitOfWork),
                        existingWorkingCopy(element, unitOfWork), container, unitOfWork);
            }
            return container;
        }
        return existingWorkingCopy(value, unitOfWork);
    }

    /**
     * Entity map keys use the managed working copy. Embeddable / record keys are cloned
     * through {@link MappedKeyMapContainerPolicy#buildCloneForKey} so two persistence
     * contexts do not share the same key instance.
     */
    private Object cloneMapKey(Object key, ContainerPolicy containerPolicy, UnitOfWorkImpl unitOfWork) {
        if (key == null) {
            return null;
        }
        if (containerPolicy.isMappedKeyMapPolicy()) {
            MappedKeyMapContainerPolicy mappedKeyPolicy = (MappedKeyMapContainerPolicy) containerPolicy;
            DatabaseMapping keyMapping = (DatabaseMapping) mappedKeyPolicy.getKeyMapping();
            if (keyMapping != null && keyMapping.isAggregateObjectMapping()) {
                return mappedKeyPolicy.buildCloneForKey(key, null, null, null, unitOfWork, true, false);
            }
        }
        return existingWorkingCopy(key, unitOfWork);
    }

    private Object existingWorkingCopy(Object entity, UnitOfWorkImpl unitOfWork) {
        if (entity == null) {
            return null;
        }
        ClassDescriptor descriptor = unitOfWork.getDescriptor(entity);
        if (descriptor == null || descriptor.isDescriptorTypeAggregate()) {
            return entity;
        }
        Object registered = unitOfWork.checkIfAlreadyRegistered(entity, descriptor);
        if (registered != null) {
            return registered;
        }
        Object primaryKey = descriptor.getObjectBuilder().extractPrimaryKeyFromObject(entity, unitOfWork, true);
        if (primaryKey != null && unitOfWork.getParentIdentityMapSession(descriptor, false, true)
                .getIdentityMapAccessorInstance()
                .containsObjectInIdentityMap(primaryKey, entity.getClass(), descriptor)) {
            return unitOfWork.registerExistingObject(entity, true);
        }
        return entity;
    }

    /**
     * Persist-time wrap. The container is replaced; the elements stay the instances the application supplied.
     */
    private Object wrapCollection(Object value, DatabaseMapping mapping, Session session) {
        if (!mapping.isCollectionMapping() || !(session instanceof AbstractSession abstractSession)
                || value instanceof IndirectContainer) {
            return value;
        }
        return copyCollectionContainer(value, (CollectionMapping) mapping, abstractSession);
    }

    /**
     * Aggregate-collection elements use a cloned descriptor. {@code session.getDescriptor(recordClass)}
     * is the uninitialized original, whose direct mappings never received
     * {@code eclipselink.temporal.mutable}, so a {@code Date} would be copied by reference.
     */
    private ClassDescriptor descriptorFor(Record template, Session session) {
        if (this.descriptor != null && template.getClass().equals(this.descriptor.getJavaClass())) {
            return this.descriptor;
        }
        return session == null ? null : session.getDescriptor(template.getClass());
    }

    private Object copyCollectionContainer(Object value, CollectionMapping mapping, AbstractSession session) {
        ContainerPolicy containerPolicy = mapping.getContainerPolicy();
        if (value == null) {
            return containerPolicy.containerInstance();
        }
        // Keep map keys; buildContainerClone drops them for MappedKeyMapContainerPolicy.
        Object container = containerPolicy.containerInstance(containerPolicy.sizeFor(value));
        for (Object iterator = containerPolicy.iteratorFor(value); containerPolicy.hasNext(iterator);) {
            Object element = containerPolicy.next(iterator, session);
            Object key = containerPolicy.keyFromIterator(iterator);
            containerPolicy.addInto(key, element, container, session);
        }
        return container;
    }
}
