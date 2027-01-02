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
package org.eclipse.persistence.internal.queries;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.indirection.IndirectContainer;
import org.eclipse.persistence.internal.descriptors.PersistenceObject;
import org.eclipse.persistence.internal.expressions.ConstantExpression;
import org.eclipse.persistence.internal.expressions.ExpressionIterator;
import org.eclipse.persistence.internal.expressions.ParameterExpression;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.indirection.BasicIndirectionPolicy;
import org.eclipse.persistence.internal.indirection.DatabaseValueHolder;
import org.eclipse.persistence.internal.indirection.IndirectionPolicy;
import org.eclipse.persistence.internal.indirection.NoIndirectionPolicy;
import org.eclipse.persistence.internal.indirection.UnitOfWorkValueHolder;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.mappings.AggregateObjectMapping;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.ObjectReferenceMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.sessions.DatabaseRecord;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * INTERNAL:
 * Copies the arguments of a query for a use after the execution, by objects that can be in the shared cache.
 * An entity given as argument references the unit of work that manages it, so it is replaced by an unmanaged copy.
 * The copy has only what the SQL of a comparison can need: the values of the columns of the entity.
 */
public final class DetachedArguments {

    private DetachedArguments() {
    }

    /**
     * Return a row with copies of the entities in the given row, or the given row if there is nothing to replace.
     *
     * @param row the arguments, can be null
     * @param criteria the selection criteria that use the arguments, can be null
     * @param session a session with the descriptors of the entities
     */
    public static AbstractRecord detach(AbstractRecord row, Expression criteria, AbstractSession session) {
        if (row == null || session == null) {
            return row;
        }
        AbstractRecord result = row;
        List<?> values = row.getValues();
        for (int index = 0; index < values.size(); index++) {
            Object value = values.get(index);
            Object detached = detachArgument(value, session);
            if (detached != value) {
                if (result == row) {
                    if (navigatesFromParameter(criteria)) {
                        // The expression can read anything that is reachable from the entity.
                        return row;
                    }
                    result = row.clone();
                }
                result.replaceAt(detached, index);
            }
        }
        return result;
    }

    private static Object detachArgument(Object value, AbstractSession session) {
        if (value instanceof ParameterExpression.ConvertedValue) {
            return value;
        }
        if (value instanceof Collection<?> elements) {
            // Always a list, because hashCode() and equals() of an entity can need more than the copy has.
            List<Object> result = new ArrayList<>(elements.size());
            boolean changed = false;
            for (Object element : elements) {
                Object detached = detachArgument(element, session);
                changed |= detached != element;
                result.add(detached);
            }
            if (changed) {
                return result;
            }
            if (value instanceof IndirectContainer<?>) {
                // A lazy collection of an entity references the unit of work, whatever its elements are.
                // A converter can expect a set.
                return value instanceof Set<?> ? new LinkedHashSet<>(result) : result;
            }
            return value;
        }
        // A class of the platform is never mapped, and a lookup of it is not cached.
        if (value == null || value.getClass().getClassLoader() == null) {
            return value;
        }
        ClassDescriptor descriptor = session.getDescriptor(value);
        if (descriptor == null || descriptor.getJavaClass() != value.getClass()) {
            return value;
        }
        Object copy = descriptor.isAggregateDescriptor()
                ? copyEmbeddable(value, descriptor) : copy(value, descriptor, null, session);
        return copy == null ? value : copy;
    }

    /**
     * Return a copy without the change listener that weaving adds, or null if that is not possible or not needed.
     * Each embedded mapping has its own descriptor, and the one of the class is not initialized, so its
     * mappings cannot read the object.
     */
    private static Object copyEmbeddable(Object embeddable, ClassDescriptor descriptor) {
        if (!(embeddable instanceof ChangeTracker tracker) || tracker._persistence_getPropertyChangeListener() == null
                || !(embeddable instanceof PersistenceObject woven)) {
            return null;
        }
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (!mapping.isAbstractDirectMapping()) {
                return null;
            }
        }
        Object copy = woven._persistence_shallow_clone();
        ((ChangeTracker) copy)._persistence_setPropertyChangeListener(null);
        return copy;
    }

    /**
     * Return a copy without a reference to the unit of work, or null if that is not possible.
     *
     * @param joinFields the fields of the object that an eager relationship joins on, or null for an argument, whose
     *        relationships can all be compared. Only relationships in the primary key or with such a field are copied.
     */
    private static Object copy(Object object, ClassDescriptor descriptor, Collection<DatabaseField> joinFields, AbstractSession session) {
        if (descriptor == null || descriptor.hasWrapperPolicy()) {
            return null;
        }
        Object copy = descriptor.getObjectBuilder().buildNewInstance();
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (mapping.isTransformationMapping() && !mapping.getFields().isEmpty()) {
                // The code that writes the columns can read anything that is reachable from the object.
                return null;
            }
            if (mapping.isWriteOnly()) {
                continue;
            }
            boolean isKey = descriptor.getObjectBuilder().isPrimaryKeyMapping(mapping);
            if (!isKey && descriptor.hasFetchGroupManager()
                    && !descriptor.getFetchGroupManager().isAttributeFetched(object, mapping.getAttributeName())) {
                // Reading it would load the object. The query was executed without it, so the copy does not need it.
                continue;
            }
            Object attribute;
            if (mapping.isAbstractDirectMapping()) {
                attribute = mapping.getAttributeValueFromObject(object);
            } else if (mapping.isAggregateObjectMapping()) {
                attribute = mapping.getAttributeValueFromObject(object);
                if (attribute != null && !(attribute instanceof Record)) {
                    ClassDescriptor aggregate = ((AggregateObjectMapping) mapping).getReferenceDescriptor(attribute.getClass(), session);
                    attribute = copy(attribute, aggregate, isKey ? null : joinFields, session);
                    if (attribute == null) {
                        return null;
                    }
                }
            } else if (mapping.isOneToOneMapping() && ((ObjectReferenceMapping) mapping).isForeignKeyRelationship()) {
                ObjectReferenceMapping reference = (ObjectReferenceMapping) mapping;
                boolean isJoined = joinFields != null && !isKey;
                if (isJoined && Collections.disjoint(joinFields, reference.getForeignKeyFields())) {
                    continue;
                }
                if (reference.getIndirectionPolicy() instanceof BasicIndirectionPolicy) {
                    if (reference instanceof OneToOneMapping toOne && !isForeignKeyAvailable(toOne, object, session)) {
                        // As for an attribute that is not fetched, the query was executed without it.
                        continue;
                    }
                    AbstractRecord foreignKey = new DatabaseRecord();
                    for (DatabaseField field : reference.getForeignKeyFields()) {
                        foreignKey.put(field, reference.valueFromObject(object, field, session));
                    }
                    attribute = new ForeignKeyHolder(foreignKey);
                } else if (!isJoined && reference.getIndirectionPolicy() instanceof NoIndirectionPolicy) {
                    attribute = reference.getAttributeValueFromObject(object);
                    if (attribute != null) {
                        Collection<DatabaseField> targetFields = reference instanceof OneToOneMapping toOne
                                ? toOne.getSourceToTargetKeyFields().values() : List.of();
                        attribute = copy(attribute, session.getDescriptor(attribute), targetFields, session);
                        if (attribute == null) {
                            return null;
                        }
                    }
                } else {
                    // Includes a chain of eager relationships, which could have a cycle.
                    return null;
                }
            } else if (isKey || !mapping.getFields().isEmpty()) {
                return null;
            } else {
                // No column of the entity.
                continue;
            }
            mapping.setAttributeValueInObject(copy, attribute);
        }
        return copy;
    }

    /**
     * Return whether the foreign key can be read without loading anything.
     */
    private static boolean isForeignKeyAvailable(OneToOneMapping reference, Object object, AbstractSession session) {
        IndirectionPolicy policy = reference.getIndirectionPolicy();
        Object attribute = reference.getAttributeValueFromObject(object);
        if (!policy.objectIsInstantiated(attribute)) {
            // There is no row if the target was in the shared cache.
            return policy.extractReferenceRow(attribute) != null;
        }
        Object target = reference.getRealAttributeValueFromObject(object, session);
        if (target == null) {
            return true;
        }
        ClassDescriptor descriptor = session.getDescriptor(target);
        if (descriptor == null) {
            return false;
        }
        for (DatabaseField field : reference.getSourceToTargetKeyFields().values()) {
            if (!isFieldAvailable(target, descriptor, field, session)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isFieldAvailable(Object object, ClassDescriptor descriptor, DatabaseField field, AbstractSession session) {
        DatabaseMapping mapping = descriptor.getObjectBuilder().getMappingForField(field);
        if (mapping == null) {
            return false;
        }
        if (!descriptor.getObjectBuilder().isPrimaryKeyMapping(mapping) && descriptor.hasFetchGroupManager()
                && !descriptor.getFetchGroupManager().isAttributeFetched(object, mapping.getAttributeName())) {
            return false;
        }
        if (mapping instanceof AggregateObjectMapping aggregate) {
            Object embeddable = aggregate.getAttributeValueFromObject(object);
            return embeddable == null
                    || isFieldAvailable(embeddable, aggregate.getReferenceDescriptor(embeddable.getClass(), session), field, session);
        }
        return !(mapping instanceof OneToOneMapping reference) || isForeignKeyAvailable(reference, object, session);
    }

    /**
     * Return whether the criteria read an attribute of a parameter, as in {@code getParameter("p").get("name")}.
     */
    private static boolean navigatesFromParameter(Expression criteria) {
        if (criteria == null) {
            return false;
        }
        ExpressionIterator<Boolean> iterator = new ExpressionIterator<>() {
            @Override
            public void iterate(Expression each) {
                if (each instanceof ParameterExpression parameter && parameter.getBaseExpression() instanceof ParameterExpression) {
                    setResult(Boolean.TRUE);
                } else if (each instanceof ConstantExpression constant && constant.getValue() instanceof Collection<?> elements) {
                    for (Object element : elements) {
                        if (element instanceof Expression expression) {
                            expression.iterateOn(this);
                        }
                    }
                }
            }

            @Override
            public boolean shouldIterateOverSubSelects() {
                return true;
            }
        };
        iterator.setResult(Boolean.FALSE);
        iterator.iterateOn(criteria);
        return iterator.getResult();
    }

    /** Has the foreign key of a reference, which is read from the row as long as the holder is not instantiated. */
    private static final class ForeignKeyHolder extends DatabaseValueHolder<Object> {
        private static final long serialVersionUID = 1L;

        private ForeignKeyHolder(AbstractRecord row) {
            this.row = row;
        }

        @Override
        protected Object instantiate() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Object instantiateForUnitOfWorkValueHolder(UnitOfWorkValueHolder<Object> unitOfWorkValueHolder) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isPessimisticLockingValueHolder() {
            return false;
        }
    }
}
