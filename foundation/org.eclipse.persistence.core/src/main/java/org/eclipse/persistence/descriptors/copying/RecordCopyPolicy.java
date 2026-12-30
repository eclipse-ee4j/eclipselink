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
import org.eclipse.persistence.internal.descriptors.RecordInstantiationPolicy;
import org.eclipse.persistence.internal.descriptors.UnmappedComponentAccessor;
import org.eclipse.persistence.internal.helper.TemporalValueCopy;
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
import org.eclipse.persistence.mappings.foundation.AbstractTransformationMapping;
import org.eclipse.persistence.sessions.Session;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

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

    /** INTERNAL: Returned by the function of {@link #buildDetachedClone} for a component that is null in the clone. */
    public static final Object NULL_COMPONENT = new Object();

    /** Types without mutable state. A value of any other type, except enums and primitives, may change. */
    private static final Set<Class<?>> IMMUTABLE_TYPES = Set.of(
            Boolean.class, Byte.class, Character.class, Short.class, Integer.class, Long.class, Float.class, Double.class,
            String.class, BigInteger.class, BigDecimal.class, UUID.class,
            Instant.class, LocalDate.class, LocalTime.class, LocalDateTime.class, OffsetTime.class, OffsetDateTime.class,
            ZonedDateTime.class, ZoneOffset.class, Year.class, YearMonth.class, MonthDay.class, Duration.class, Period.class);

    /** Whether nothing in the records can change, null if not known yet. */
    private transient volatile Boolean immutable;

    /**
     * The backup clone currently being built on this thread. A subclass that
     * delegates to {@link #buildClone} keeps backup semantics for that one call.
     */
    private static final ThreadLocal<BackupRequest> BACKUP = new ThreadLocal<>();

    private record BackupRequest(RecordCopyPolicy policy, Object source, Session session) {
    }

    public RecordCopyPolicy() {
        super();
    }

    @Override
    public void setDescriptor(ClassDescriptor descriptor) {
        super.setDescriptor(descriptor);
        this.immutable = null;
    }

    @Override
    public Object buildClone(Object domainObject, Session session) throws DescriptorException {
        BackupRequest request = getClass() == RecordCopyPolicy.class ? null : BACKUP.get();
        boolean backup = request != null && request.policy == this
                && request.source == domainObject && request.session == session;
        return cloneRecord((Record) domainObject, session, false, backup);
    }

    /**
     * Clone a new record for {@code persist()}. Collection components become managed containers
     * (so {@code Collections.emptyList()} can be mutated), but element identity is preserved.
     * Cascade persist then registers the application instances. Without cascade, those instances
     * stay transient and flush fails instead of inserting a clone (Jakarta Persistence 3.2 §3.3.4).
     */
    public Object buildClonePreservingReferences(Object domainObject, Session session) throws DescriptorException {
        return cloneRecord((Record) domainObject, session, true, false);
    }

    /**
     * Backup shares non-mutable {@code Date} and {@code Calendar} components with the working
     * copy. An independent copy would make deferred change detection flush {@code setTime}.
     * {@code byte[]} and {@code char[]} are still copied.
     */
    @Override
    public Object buildBackupClone(Object object, Session session) throws DescriptorException {
        if (getClass() == RecordCopyPolicy.class) {
            return cloneRecord((Record) object, session, false, true);
        }
        // Preserve the application's buildClone override. If it delegates to super,
        // only that copy of this record should use backup semantics.
        BackupRequest previous = BACKUP.get();
        BACKUP.set(new BackupRequest(this, object, session));
        try {
            return buildClone(object, session);
        } finally {
            if (previous == null) {
                BACKUP.remove();
            } else {
                BACKUP.set(previous);
            }
        }
    }

    @Override
    public boolean buildsNewInstance() {
        return true;
    }

    // Limited functionality: some complex nested objects should not be cloned.
    private <R extends Record> R cloneRecord(R template, Session session, boolean preserveReferences, boolean shareTemporal) {
        return cloneRecord(template, session, preserveReferences, shareTemporal, null, null);
    }

    /**
     * INTERNAL: Supply detached components before calling the canonical constructor.
     * The source record may still be reachable through another object graph.
     *
     * @param copyComponent called for embeddables and relationships that are not null. It returns null to let this policy
     *        copy the value, and {@link #NULL_COMPONENT} for a component that is null in the clone.
     */
    public Record buildDetachedClone(Record template, Session session,
            BiFunction<DatabaseMapping, Object, Object> copyComponent) {
        return cloneRecord(template, session, false, false, null, copyComponent);
    }

    /**
     * @param nestedDescriptor when cloning a nested embeddable record, the
     *        AggregateObjectMapping's initialized (cloned) reference descriptor.
     *        {@code session.getDescriptor(nestedClass)} is the uninitialized template
     *        and would skip mutable temporal cloning.
     * @param shareTemporal when true, a non-mutable {@code Date} or {@code Calendar}
     *        stays the working instance. Nested records and class embeddables receive
     *        the same flag. Merge leaves this false so the cache gets its own copy.
     */
    private <R extends Record> R cloneRecord(R template, Session session, boolean preserveReferences,
            boolean shareTemporal, ClassDescriptor nestedDescriptor,
            BiFunction<DatabaseMapping, Object, Object> copyComponent) {
        try {
            @SuppressWarnings("unchecked")
            Class<R> recordClass = (Class<R>) template.getClass();
            RecordComponent[] components = RecordInstantiationPolicy.getRecordComponents(recordClass);
            Object[] values = new Object[components.length];
            ClassDescriptor descriptor = nestedDescriptor != null ? nestedDescriptor : descriptorFor(template, session);
            for (int i = 0; i < components.length; i++) {
                RecordComponent component = components[i];
                DatabaseMapping mapping = descriptor != null
                        ? descriptor.getMappingForAttributeName(component.getName()) : null;
                Object value = UnmappedComponentAccessor.getAccessor(recordClass, component.getName(), mapping)
                        .getAttributeValueFromObject(template);
                if (value instanceof Record nested) {
                    ClassDescriptor childDescriptor = null;
                    if (mapping != null && mapping.isAggregateObjectMapping()) {
                        childDescriptor = mapping.getReferenceDescriptor();
                    }
                    value = cloneRecord(nested, session, preserveReferences, shareTemporal, childDescriptor,
                            childDescriptor == null ? null : copyComponent);
                } else if (copyComponent != null && value != null && mapping != null
                        && (mapping.isAggregateObjectMapping() || mapping.isForeignReferenceMapping())) {
                    Object detached = copyComponent.apply(mapping, value);
                    if (detached == null) {
                        detached = cloneMappedValue(value, mapping, session, shareTemporal);
                    }
                    value = detached == NULL_COMPONENT ? null : detached;
                } else if (mapping != null) {
                    value = preserveReferences
                            ? wrapCollection(value, mapping, session)
                            : cloneMappedValue(value, mapping, session, shareTemporal);
                }
                values[i] = value;
            }
            return RecordInstantiationPolicy.getCanonicalConstructor(recordClass).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Record clone failed: " + e, e);
        }
    }

    /**
     * INTERNAL:
     * PERF: Return whether nothing in a record can change, because it holds only immutable values and embedded records
     * for which the same is true. The working copy of an entity and its backup can have the same instance of such a record.
     * <p>
     * It must not be used to share a record between persistence contexts or with the shared cache. Change sets and the
     * commit manager work by instance, so an application that gives the record to a second entity could lose a row.
     * <p>
     * A subclass can copy records in its own way, so this returns false for it unless it overrides this method.
     */
    public boolean isImmutable() {
        Boolean result = this.immutable;
        if (result == null) {
            if (getClass() != RecordCopyPolicy.class) {
                return false;
            }
            if (this.descriptor == null || !this.descriptor.isFullyInitialized()) {
                return false;
            }
            result = hasOnlyImmutableComponents();
            this.immutable = result;
        }
        return result;
    }

    private boolean hasOnlyImmutableComponents() {
        for (RecordComponent component : RecordInstantiationPolicy.getRecordComponents(this.descriptor.getJavaClass())) {
            Class<?> type = component.getType();
            DatabaseMapping mapping = this.descriptor.getMappingForAttributeName(component.getName());
            // The value can be of a subclass with mutable state, for example of BigDecimal.
            if (isMutable(mapping)) {
                return false;
            }
            if (!type.isPrimitive() && !type.isEnum() && !IMMUTABLE_TYPES.contains(type)
                    && !isImmutableEmbeddable(mapping)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isMutable(DatabaseMapping mapping) {
        return mapping instanceof AbstractDirectMapping direct && direct.isMutable()
                || mapping instanceof AbstractTransformationMapping transformation && transformation.isMutable();
    }

    private static boolean isImmutableEmbeddable(DatabaseMapping mapping) {
        return mapping != null && mapping.isAggregateObjectMapping()
                && mapping.getReferenceDescriptor().getCopyPolicy() instanceof RecordCopyPolicy policy && policy.isImmutable();
    }

    /**
     * Unit-of-work and shared-cache copies. Only existing relationship targets are registered.
     * Mutable direct values are copied through the mapping so persistence contexts do not share them.
     */
    private Object cloneMappedValue(Object value, DatabaseMapping mapping, Session session, boolean shareTemporal) {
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
            return cloneClassEmbeddable(value, mapping, abstractSession, shareTemporal);
        }
        if (mapping instanceof AbstractDirectMapping directMapping && session instanceof AbstractSession abstractSession) {
            // Backup shares a non-mutable Date or Calendar so deferred detection still sees ==.
            if (shareTemporal && !directMapping.isMutable() && TemporalValueCopy.isSharedMutableTemporal(value)) {
                return value;
            }
            return cloneDirectValue(value, directMapping, abstractSession);
        }
        return value;
    }

    /**
     * INTERNAL:
     * Copy a value that can change. A unit of work also gets its own arrays.
     */
    public static Object cloneDirectValue(Object value, AbstractDirectMapping mapping, AbstractSession session) {
        Object cloned = mapping.buildElementClone(value, null, null, null, session, false, false);
        return cloned == value && session instanceof UnitOfWorkImpl ? copyArray(value) : cloned;
    }

    /**
     * A class embeddable stored in a record is not itself a record, so the canonical
     * constructor would otherwise keep the shared-cache instance. Relationship targets
     * use the same rule as a relationship declared on the record: an existing target
     * is registered, and a new target stays the application instance.
     */
    private Object cloneClassEmbeddable(Object value, DatabaseMapping mapping, AbstractSession session, boolean shareTemporal) {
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
        // buildClone copied them. Backup has to build again so non-mutable temporals stay shared.
        if (clone instanceof Record) {
            if (shareTemporal) {
                return descriptor.getCopyPolicy().buildBackupClone(value, session);
            }
            return clone;
        }
        for (DatabaseMapping attribute : descriptor.getMappings()) {
            Object attributeValue = attribute.getAttributeValueFromObject(value);
            attribute.setAttributeValueInObject(clone, cloneMappedValue(attributeValue, attribute, session, shareTemporal));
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
