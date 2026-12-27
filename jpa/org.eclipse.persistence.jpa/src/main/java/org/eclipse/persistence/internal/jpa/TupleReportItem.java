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

import jakarta.persistence.Tuple;
import jakarta.persistence.TupleElement;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.persistence.exceptions.ConversionException;
import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.queries.ConstructorReportItem;
import org.eclipse.persistence.queries.ReportQuery;

/** Packages the select items of a JPQL query as a {@link Tuple}. */
final class TupleReportItem extends ConstructorReportItem {

    @Serial
    private static final long serialVersionUID = 1L;

    private final List<TupleElement<?>> elements;
    private final Class<?>[] valueTypes;

    /**
     * @param types the types of the query's items, null for an item with an unknown type
     */
    TupleReportItem(ReportQuery query, Class<?>[] types) {
        super("result");
        List<TupleElement<?>> elements = new ArrayList<>();
        List<Class<?>> valueTypes = new ArrayList<>();
        List<ReportItem> items = query.getItems();
        for (int index = 0; index < items.size(); index++) {
            ReportItem item = items.get(index);
            Class<?> type = valueType(item, types[index]);
            String alias = item.getAlias();
            if (item.getKeyItemCount() > 1) {
                // The items of a composite key are one select item
                int end = index + item.getKeyItemCount();
                item = new KeyReportItem(items.subList(index, end));
                type = item.getResultType();
                index = end - 1;
            }
            addItem(item);
            valueTypes.add(type);
            elements.add(new TupleResult.Element<>(type, alias));
        }
        this.elements = List.copyOf(elements);
        setResultType(Tuple.class);
        this.valueTypes = valueTypes.toArray(Class<?>[]::new);
        // The values are converted when the tuple is built
        Class<?>[] unconverted = new Class<?>[this.valueTypes.length];
        Arrays.fill(unconverted, Object.class);
        setConstructorArgTypes(unconverted);
    }

    private static Class<?> valueType(ReportItem item, Class<?> type) {
        // An enum literal is selected as its ordinal, which can't be converted
        boolean unconverted = type == null || Enum.class.isAssignableFrom(type) && item.getMapping() == null;
        return unconverted ? Object.class : type;
    }

    /** Return the items as the query selected them, before they were packaged. */
    List<ReportItem> getSelectItems() {
        List<ReportItem> items = new ArrayList<>();
        for (ReportItem item : getReportItems()) {
            if (item instanceof KeyReportItem key) {
                items.addAll(key.getReportItems());
            } else {
                items.add(item);
            }
        }
        return items;
    }

    /** There is no constructor to look up. */
    @Override
    public void initialize(ReportQuery query) {
        for (ReportItem item : getReportItems()) {
            item.initialize(query);
        }
    }

    @Override
    public Object buildResult(Object[] values, ReportQuery query) {
        for (int index = 0; index < values.length; index++) {
            values[index] = convert(values[index], valueTypes[index]);
        }
        return new TupleResult(elements, values);
    }

    /** Convert a value to the type of its element, a driver may return another one. */
    private static Object convert(Object value, Class<?> type) {
        try {
            return ConversionManager.getDefaultManager().convertObject(value, type);
        } catch (ConversionException exception) {
            // COALESCE or CASE returns the column value of an attribute which has a converter
            return value;
        }
    }
}
