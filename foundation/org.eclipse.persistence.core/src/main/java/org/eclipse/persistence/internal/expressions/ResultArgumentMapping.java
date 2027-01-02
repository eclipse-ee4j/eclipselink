/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.expressions;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.converters.Converter;
import org.eclipse.persistence.mappings.converters.ConverterClass;
import org.eclipse.persistence.mappings.converters.EnumTypeConverter;
import org.eclipse.persistence.mappings.converters.ObjectTypeConverter;
import org.eclipse.persistence.mappings.converters.TypeConversionConverter;
import org.eclipse.persistence.mappings.foundation.AbstractColumnMapping;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ReportQuery;

/**
 * Finds the mapping that converts the selected value of a CASE, COALESCE or NULLIF function. Such a function
 * returns the column value of one of its arguments, so there is one only if all of them are converted in the same way.
 */
public final class ResultArgumentMapping {

    private final AbstractSession session;
    private final List<DatabaseMapping> mappings = new ArrayList<>();
    private final List<Object> constants = new ArrayList<>();
    private boolean hasParameter;

    private ResultArgumentMapping(AbstractSession session) {
        this.session = session;
    }

    /** Return the mapping, or null if the database value has to be returned as it is. */
    static DatabaseMapping find(FunctionExpression function, DatabaseQuery query, ClassDescriptor descriptor, AbstractSession session) {
        ResultArgumentMapping arguments = new ResultArgumentMapping(session);
        return arguments.collect(function, query, descriptor, false) ? arguments.commonMapping() : null;
    }

    /**
     * Collect the mappings and values the result can come from. Return false if it can come from anything else.
     * A value beside an attribute is converted to a column value, see FunctionExpression.conversionBase.
     */
    private boolean collect(Expression expression, DatabaseQuery query, ClassDescriptor descriptor, boolean besideAttribute) {
        if (expression.isValueExpression()) {
            return collectValue(expression, query, descriptor, besideAttribute);
        }
        if (expression.isSubSelectExpression()) {
            ReportQuery subQuery = ((SubSelectExpression) expression).getSubQuery();
            List<ReportItem> items = subQuery.getItems();
            return items.size() == 1 && items.get(0).getAttributeExpression() != null
                    && subQuery.getReferenceClass() != null
                    && collect(items.get(0).getAttributeExpression(), subQuery, session.getDescriptor(subQuery.getReferenceClass()), false);
        }
        if (expression.isFunctionExpression()) {
            FunctionExpression function = (FunctionExpression) expression;
            if (function.getOperator() == null) {
                return false;
            }
            int selector = function.getOperator().getSelector();
            if (selector == ExpressionOperator.Maximum || selector == ExpressionOperator.Minimum) {
                return collect(function.getBaseExpression(), query, descriptor, false);
            }
            return function.returnsArgument() && collectArguments(function, query, descriptor,
                    besideAttribute || FunctionExpression.conversionBase(function) != null);
        }
        return expression.isQueryKeyExpression() && collectAttribute(expression, query, descriptor);
    }

    private boolean collectAttribute(Expression attribute, DatabaseQuery query, ClassDescriptor descriptor) {
        DatabaseMapping mapping = attribute.getLeafMapping(query, descriptor, session);
        if (!(mapping instanceof AbstractColumnMapping)
                && !(mapping instanceof DirectCollectionMapping && !attribute.isMapEntryExpression())) {
            return false;
        }
        this.mappings.add(mapping);
        return true;
    }

    private boolean collectArguments(FunctionExpression function, DatabaseQuery query, ClassDescriptor descriptor, boolean besideAttribute) {
        List<Expression> children = function.getChildren();
        if (function.getOperator().getSelector() == ExpressionOperator.NullIf) {
            // Only the first argument is returned. A value is converted like the attribute it is compared with.
            int found = this.mappings.size();
            return collect(children.get(0), query, descriptor, besideAttribute)
                    && (this.mappings.size() > found || collect(children.get(1), query, descriptor, besideAttribute));
        }
        for (int index = 0; index < children.size(); index++) {
            if (function.isResultArgument(index) && !collect(children.get(index), query, descriptor, besideAttribute)) {
                return false;
            }
        }
        return true;
    }

    private boolean collectValue(Expression value, DatabaseQuery query, ClassDescriptor descriptor, boolean besideAttribute) {
        if (value instanceof ConstantExpression constant) {
            if (constant.getValue() == null) {
                return true;
            }
            this.constants.add(constant.getValue());
        }
        this.hasParameter |= value.isParameterExpression();
        Expression localBase = FunctionExpression.localBaseOf(value);
        if (localBase == null || localBase.getClass() == ExpressionBuilder.class) {
            // COALESCE(MAX(e.price), 3) returns 3 as it is
            return besideAttribute;
        }
        // The value has a conversion of its own
        return localBase.isQueryKeyExpression() && collectAttribute(localBase, query, descriptor);
    }

    private DatabaseMapping commonMapping() {
        if (this.mappings.isEmpty()) {
            return null;
        }
        DatabaseMapping common = this.mappings.get(0);
        Class<?> type = valueType(common);
        if (converter(common) == null && (common instanceof DirectCollectionMapping
                || type == null || Number.class.isAssignableFrom(type))) {
            // Nothing to convert, or a plain number: the database promotes it, so COALESCE(e.integer, 1.5) is not an integer
            return null;
        }
        if (converter(common) != null && !bindsColumnValues(common, type)) {
            return null;
        }
        for (DatabaseMapping mapping : this.mappings) {
            if (mapping != common && !convertsAlike(common, mapping)) {
                return null;
            }
        }
        for (Object constant : this.constants) {
            // A constant of another type was not converted to a column value, see FunctionExpression.convertsFaithfully
            if (type != null && !type.isInstance(constant)) {
                return null;
            }
        }
        return common;
    }

    /**
     * Return false if a value beside an attribute with a converter may be bound as it is, so that the converter must not read it:
     * a date, see FunctionExpression.temporalAttribute, and a parameter that can be a number of another type.
     */
    private boolean bindsColumnValues(DatabaseMapping mapping, Class<?> type) {
        if (type == null) {
            return true;
        }
        if (Date.class.isAssignableFrom(type) && !(converter(mapping) instanceof TypeConversionConverter)) {
            return !this.hasParameter && this.constants.isEmpty();
        }
        return !this.hasParameter || !Number.class.isAssignableFrom(type);
    }

    private static boolean convertsAlike(DatabaseMapping first, DatabaseMapping second) {
        Converter converter = converter(first);
        return converter == null ? converter(second) == null && valueType(first) == valueType(second)
                : convertsAlike(converter, converter(second));
    }

    private static boolean convertsAlike(Converter first, Converter second) {
        if (first.equals(second)) {
            return true;
        }
        if (second == null || first.getClass() != second.getClass()) {
            return false;
        }
        if (first instanceof ConverterClass<?, ?, ?> converter) {
            return converter.getAttributeConverter().getClass() == ((ConverterClass<?, ?, ?>) second).getAttributeConverter().getClass();
        }
        if (first instanceof ObjectTypeConverter converter) {
            ObjectTypeConverter other = (ObjectTypeConverter) second;
            // An enum converter keeps the names of the enum constants, so equal names are not enough
            return enumClass(first) == enumClass(second)
                    && converter.getFieldToAttributeValues().equals(other.getFieldToAttributeValues())
                    && Objects.equals(converter.getDefaultAttributeValue(), other.getDefaultAttributeValue());
        }
        return first instanceof TypeConversionConverter converter
                && converter.getObjectClass() == ((TypeConversionConverter) second).getObjectClass()
                && converter.getDataClass() == ((TypeConversionConverter) second).getDataClass();
    }

    private static Class<?> enumClass(Converter converter) {
        return converter instanceof EnumTypeConverter enumConverter ? enumConverter.getEnumClass() : null;
    }

    /** Return the type of a converted value, null if it is not known. */
    private static Class<?> valueType(DatabaseMapping mapping) {
        Class<?> enumClass = enumClass(converter(mapping));
        return enumClass != null ? enumClass : Helper.getObjectClass(mapping.getAttributeClassification());
    }

    private static Converter converter(DatabaseMapping mapping) {
        return mapping instanceof DirectCollectionMapping collection ? collection.getValueConverter()
                : ((AbstractColumnMapping) mapping).getConverter();
    }

    /** Return the type of the column values the converter of the mapping expects, null if it is not known or there is no converter. */
    public static Class<?> converterInputType(DatabaseMapping mapping) {
        if (!(mapping instanceof AbstractColumnMapping) && !(mapping instanceof DirectCollectionMapping)) {
            return null;
        }
        Converter converter = converter(mapping);
        if (converter instanceof ConverterClass) {
            return mapping instanceof DirectCollectionMapping collection
                    ? collection.getDirectField().getType() : mapping.getField().getType();
        }
        if (converter instanceof ObjectTypeConverter typeConverter) {
            return typeConverter.getFieldClassification();
        }
        return converter instanceof TypeConversionConverter typeConverter ? typeConverter.getDataClass() : null;
    }
}
