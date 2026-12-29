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
package org.eclipse.persistence.internal.jpa;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.persistence.descriptors.CMPPolicy;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.queries.ConstructorReportItem;
import org.eclipse.persistence.queries.ReportQuery;

/** Packages the id attributes which the JPQL function ID selects as the key of the entity, such as its id class. */
final class KeyReportItem extends ConstructorReportItem {

    @Serial
    private static final long serialVersionUID = 1L;

    private final ClassDescriptor entity;

    KeyReportItem(List<ReportItem> items) {
        super(items.get(0).getName());
        this.entity = items.get(0).getKeyDescriptor();
        checkIdAttributes(items);
        Class<?>[] valueTypes = new Class<?>[items.size()];
        Arrays.fill(valueTypes, Object.class);
        setResultType(ConversionManager.getObjectClass(entity.getCMPPolicy().getPKClass()));
        setConstructorArgTypes(valueTypes);
        setReportItems(new ArrayList<>(items));
    }

    /**
     * The JPQL function ID doesn't select all attributes if the id are several entities and one of them has a composite
     * key.
     */
    private void checkIdAttributes(List<ReportItem> items) {
        if (items.stream().anyMatch(this::selectsEntity)) {
            return;
        }
        List<DatabaseField> missing = new ArrayList<>(entity.getPrimaryKeyFields());
        for (ReportItem item : items) {
            missing.removeAll(idMapping(item).getFields());
        }
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("ID can't be selected as a tuple element for the entity " + entity.getAlias()
                    + ", because its id consists of several entities and one of them has a composite key");
        }
    }

    private DatabaseMapping idMapping(ReportItem item) {
        return entity.getObjectBuilder().getMappingForAttributeName(item.getAttributeExpression().getName());
    }

    /** The id class has no constructor for the values. */
    @Override
    public void initialize(ReportQuery query) {
        for (ReportItem item : getReportItems()) {
            item.initialize(query);
        }
    }

    /**
     * An outer join may find no entity. The values don't tell it, a primitive attribute has a default value. For an item
     * which is an entity only the value tells it, the first column needn't be a part of the key.
     */
    @Override
    protected boolean isMissing(AbstractRecord row) {
        return getReportItems().stream().allMatch(item ->
                !isEntity(item) && row.getValues().get(item.getResultIndex()) == null);
    }

    private static boolean isEntity(ReportItem item) {
        return item.getMapping() == null && item.getDescriptor() != null;
    }

    /** The entity itself is selected in place of an embedded or a derived id with one column. */
    private boolean selectsEntity(ReportItem item) {
        return isEntity(item) && entity.getJavaClass().isAssignableFrom(item.getDescriptor().getJavaClass());
    }

    @Override
    public Object buildResult(Object[] values, ReportQuery query) {
        CMPPolicy policy = entity.getCMPPolicy();
        Map<String, Object> attributeValues = new HashMap<>();
        Map<DatabaseField, Object> fieldValues = new HashMap<>();
        for (int index = 0; index < values.length; index++) {
            ReportItem item = getReportItems().get(index);
            Object value = values[index];
            if (value == null && isEntity(item)) {
                return null;
            }
            if (selectsEntity(item)) {
                return policy.createPrimaryKeyInstance(value, query.getSession());
            }
            if (values.length == 1 && item.getMapping() != null && item.getMapping().isAggregateObjectMapping()) {
                // An embedded id is the key
                return value;
            }
            DatabaseMapping mapping = idMapping(item);
            if (value != null && mapping.isObjectReferenceMapping()) {
                CMPPolicy reference = mapping.getReferenceDescriptor().getCMPPolicy();
                value = reference.createPrimaryKeyInstance(value, query.getSession());
                if (values.length == 1 && reference.getPKClass() == policy.getPKClass()) {
                    // The id is the parent entity, which has the same id class
                    return value;
                }
            }
            attributeValues.put(mapping.getAttributeName(), value);
            for (DatabaseField field : mapping.getFields()) {
                fieldValues.put(field, value);
            }
        }
        return policy.createPrimaryKeyInstance(attributeValues, fieldValues);
    }
}
