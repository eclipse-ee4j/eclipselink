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
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.queries.ConstructorReportItem;
import org.eclipse.persistence.queries.ReportQuery;

/** Packages the id attributes which the JPQL function ID selects for a composite key as the id class. */
final class KeyReportItem extends ConstructorReportItem {

    @Serial
    private static final long serialVersionUID = 1L;

    private final ClassDescriptor entity;

    KeyReportItem(List<ReportItem> items) {
        super(items.get(0).getName());
        this.entity = items.get(0).getKeyDescriptor();
        Class<?>[] valueTypes = new Class<?>[items.size()];
        Arrays.fill(valueTypes, Object.class);
        setResultType(entity.getCMPPolicy().getPKClass());
        setConstructorArgTypes(valueTypes);
        setReportItems(new ArrayList<>(items));
    }

    /** The id class has no constructor for the values. */
    @Override
    public void initialize(ReportQuery query) {
        for (ReportItem item : getReportItems()) {
            item.initialize(query);
        }
    }

    /** An outer join may find no entity. The values don't tell it, a primitive attribute has a default value. */
    @Override
    protected boolean isMissing(AbstractRecord row) {
        return getReportItems().stream().allMatch(item -> row.getValues().get(item.getResultIndex()) == null);
    }

    @Override
    public Object buildResult(Object[] values, ReportQuery query) {
        CMPPolicy policy = entity.getCMPPolicy();
        Map<DatabaseField, Object> fieldValues = new HashMap<>();
        for (int index = 0; index < values.length; index++) {
            ReportItem item = getReportItems().get(index);
            Object value = values[index];
            if (item.getMapping() == null && entity.getJavaClass().isInstance(value)) {
                // The entity itself is selected in place of a derived id with one column
                return policy.createPrimaryKeyInstance(value, query.getSession());
            }
            DatabaseMapping mapping = entity.getObjectBuilder().getMappingForAttributeName(item.getAttributeExpression().getName());
            if (value != null && mapping.isObjectReferenceMapping()) {
                value = mapping.getReferenceDescriptor().getCMPPolicy().createPrimaryKeyInstance(value, query.getSession());
            }
            for (DatabaseField field : mapping.getFields()) {
                fieldValues.put(field, value);
            }
        }
        return policy.createPrimaryKeyInstance(fieldValues);
    }
}
