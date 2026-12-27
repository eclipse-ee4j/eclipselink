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
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import org.eclipse.persistence.internal.helper.ConversionManager;

/** The values of one row with the elements which describe them. */
class TupleResult implements Tuple, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private final List<TupleElement<?>> elements;
    private final Object[] values;

    TupleResult(List<TupleElement<?>> elements, Object[] values) {
        this.elements = List.copyOf(elements);
        this.values = values.clone();
    }

    /** An element of a query which has no selections or mappings of its own. Elements with the same alias differ. */
    static final class Element<X> implements TupleElement<X>, Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private final Class<X> type;
        private final String alias;

        Element(Class<X> type, String alias) {
            this.type = type;
            this.alias = alias;
        }

        @Override
        public Class<? extends X> getJavaType() {
            return type;
        }

        @Override
        public String getAlias() {
            return alias;
        }
    }

    @Override
    public <X> X get(TupleElement<X> element) {
        int index = elements.indexOf(element);
        if (index < 0) {
            throw new IllegalArgumentException("Tuple element is not part of this result");
        }
        return get(index, element.getJavaType());
    }

    @Override
    public <X> X get(String alias, Class<X> type) {
        return typedValue(get(alias), type);
    }

    @Override
    public Object get(String alias) {
        int index = alias == null ? -1 : indexOf(alias);
        if (index < 0) {
            throw new IllegalArgumentException("Unknown tuple alias: " + alias);
        }
        return values[index];
    }

    /** Return the position of the alias, or -1. */
    int indexOf(String alias) {
        return indexOf(alias::equals);
    }

    final int indexOf(Predicate<String> alias) {
        for (int index = 0; index < elements.size(); index++) {
            String name = elements.get(index).getAlias();
            if (name != null && alias.test(name)) {
                return index;
            }
        }
        return -1;
    }

    @Override
    public <X> X get(int index, Class<X> type) {
        return typedValue(get(index), type);
    }

    @Override
    public Object get(int index) {
        if (index < 0 || index >= values.length) {
            throw new IllegalArgumentException("Invalid tuple index: " + index);
        }
        return values[index];
    }

    private static <X> X typedValue(Object value, Class<X> type) {
        if (type == null || value != null && !ConversionManager.getObjectClass(type).isInstance(value)) {
            throw new IllegalArgumentException("Tuple value does not match requested type");
        }
        return ConversionManager.<X>getObjectClass(type).cast(value);
    }

    @Override
    public Object[] toArray() {
        return values.clone();
    }

    @Override
    public List<TupleElement<?>> getElements() {
        return new ArrayList<>(elements);
    }
}
