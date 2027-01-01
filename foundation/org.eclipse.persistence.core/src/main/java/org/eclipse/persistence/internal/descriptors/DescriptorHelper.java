/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2014, 2025 Oracle and/or its affiliates. All rights reserved.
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
//     Tomas Kraus - Initial API and implementation
package org.eclipse.persistence.internal.descriptors;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.VersionLockingPolicy;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.AggregateChangeRecord;
import org.eclipse.persistence.internal.sessions.ObjectChangeSet;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;

import java.util.Collection;
import java.util.Iterator;

/**
 * <p><b>Purpose</b>: Define any useful static methods to manipulate with descriptors content.</p>
 */
public class DescriptorHelper {

    private enum MappingProperty { INVERSE_RELATIONSHIP, EXCLUDED_FROM_VERSIONING }

    /** Retain JPA ownership separately from native mapping writability and JPA-RS link metadata. */
    public static void markInverseRelationship(ForeignReferenceMapping mapping) {
        mapping.setProperty(MappingProperty.INVERSE_RELATIONSHIP, Boolean.TRUE);
    }

    /** Whether all changed entity data consists of associations owned by another entity. */
    public static boolean changesOnlyInverseRelationships(ObjectChangeSet changeSet, ClassDescriptor descriptor) {
        if (changeSet.isNew() || changeSet.hasVersionChange() || changeSet.hasCmpPolicyForcedUpdate()) {
            return false;
        }
        var changes = changeSet.getChanges();
        return !changes.isEmpty() && changes.stream().allMatch(change -> {
            DatabaseMapping mapping = descriptor.getMappingForAttributeName(change.getAttribute());
            if (mapping != null && change instanceof AggregateChangeRecord aggregate && aggregate.getChangedObject() instanceof ObjectChangeSet nested) {
                ClassDescriptor nestedDescriptor = nested.getDescriptor() != null ? nested.getDescriptor() : mapping.getReferenceDescriptor();
                return nestedDescriptor != null && changesOnlyInverseRelationships(nested, nestedDescriptor);
            }
            return mapping instanceof ForeignReferenceMapping && Boolean.TRUE.equals(mapping.getProperty(MappingProperty.INVERSE_RELATIONSHIP));
        });
    }

    /** Changes of this attribute alone do not increment the version of the entity. */
    public static void markExcludedFromVersioning(DatabaseMapping mapping) {
        mapping.setProperty(MappingProperty.EXCLUDED_FROM_VERSIONING, Boolean.TRUE);
    }

    /** Whether changes of this attribute alone do not increment the version of the entity. */
    public static boolean isExcludedFromVersioning(DatabaseMapping mapping) {
        return Boolean.TRUE.equals(mapping.getProperty(MappingProperty.EXCLUDED_FROM_VERSIONING));
    }

    /** Whether an attribute that is not excluded from versioning was changed, also inside an embeddable. */
    public static boolean hasVersionedChanges(ObjectChangeSet changeSet, ClassDescriptor descriptor) {
        return changeSet.getChanges().stream().anyMatch(change -> {
            DatabaseMapping mapping = descriptor.getMappingForAttributeName(change.getAttribute());
            if (mapping == null) {
                return true;
            }
            if (isExcludedFromVersioning(mapping)) {
                return false;
            }
            if (change instanceof AggregateChangeRecord aggregate && aggregate.getChangedObject() instanceof ObjectChangeSet nested
                    && !nested.getChanges().isEmpty()) {
                ClassDescriptor nestedDescriptor = nested.getDescriptor() != null ? nested.getDescriptor() : mapping.getReferenceDescriptor();
                return nestedDescriptor == null || hasVersionedChanges(nested, nestedDescriptor);
            }
            return true;
        });
    }

    /** Whether an attribute that is not excluded from versioning has another value, also inside an embeddable. */
    public static boolean hasVersionedDifference(ClassDescriptor descriptor, Object object, Object original, AbstractSession session) {
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            if (mapping.isPrimaryKeyMapping()
                    || !mapping.isAttributeValueFromObjectInstantiated(object)
                    || isExcludedFromVersioning(mapping)
                    || descriptor.getOptimisticLockingPolicy() instanceof VersionLockingPolicy policy && mapping == policy.getVersionMapping()
                    || mapping.compareObjects(object, original, session)) {
                continue;
            }
            if (mapping.isAggregateObjectMapping()) {
                Object value = mapping.getAttributeValueFromObject(object);
                Object originalValue = mapping.getAttributeValueFromObject(original);
                ClassDescriptor nested = mapping.getReferenceDescriptor();
                if (value != null && originalValue != null && value.getClass() == originalValue.getClass()
                        && value.getClass() == nested.getJavaClass()) {
                    if (hasVersionedDifference(nested, value, originalValue, session)) {
                        return true;
                    }
                    continue;
                }
            }
            return true;
        }
        return false;
    }

    /**
     * This class is just an envelope for static methods so no instances are allowed.
     */
    private DescriptorHelper() {
        throw new UnsupportedOperationException("Instances of DescriptorHelper are not allowed");
    }

    /**
     * Append list of columns from descriptor class to provided {@link StringBuilder}.
     * Use to create content of columns brackets in <code>INSERT INTO table (col1, col1) VALUES ...</code>.
     * @param target Target {@link StringBuilder}.
     * @param mappings Object attributes mappings.
     * @param separator String to separate values in list.
     */
    public static void buildColsFromMappings(final StringBuilder target,
            final Collection<DatabaseMapping> mappings, final String separator) {
        for (Iterator<DatabaseMapping> i = mappings.iterator(); i.hasNext(); ) {
            target.append(i.next().getField().getName());
            if (i.hasNext()) {
                target.append(separator);
            }
        }
    }

    /**
     * Append list of values as list of question marks from descriptor class to provided
     * {@link StringBuilder}.
     * Use to create content of <code>VALUES</code> brackets in <code>INSERT INTO table ... VALUES (?, ?) ...</code>.
     * @param target Target {@link StringBuilder}.
     * @param mappings Object attributes mappings.
     * @param separator String to separate values in list.
     */
    public static void buildValuesAsQMarksFromMappings(final StringBuilder target,
            final Collection<DatabaseMapping> mappings, final String separator) {
        final int count = mappings.size();
        if (count > 0) {
            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    target.append(separator);
                }
                target.append('?').append(i + 1);
            }
        }
    }

    /**
     * Append list of column to value bindings from descriptor class to provided {@link StringBuilder}.
     * Use to create value to column bindings of <code>SET</code> content in <code>UPDATE table SET col1 = ?2 WHERE ...</code>
     * @param target Target {@link StringBuilder}.
     * @param mappings Object attributes mappings.
     * @param keys Entity primary key fields.
     * @param valueIndex First value index in column to value bindings (e.g.
     *                   <code>column = ?&gt;valueIndex&gt;</code>).
     * @param binder String to bind value to column (e.g. <code>" = "</code>
     *               in <code>column = ?&gt;valueIndex&gt;</code>).
     * @param separator String to separate values in list.
     */
    public static void buildColsAndValuesBindingsFromMappings(final StringBuilder target,
            final Collection<DatabaseMapping> mappings, final Collection<DatabaseField> keys,
            final int valueIndex, final String binder, final String separator) {
        int idx = valueIndex;
        for (Iterator<DatabaseMapping> i = mappings.iterator(); i.hasNext();) {
            DatabaseMapping mapping = i.next();
            DatabaseField field = mapping.getField();
            if (!keys.contains(field)) {
                target.append(field.getName()).append(binder).append(++idx);
                if (i.hasNext()) {
                    target.append(separator);
                }
            }
        }

    }

}
