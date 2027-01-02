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
package org.eclipse.persistence.internal.jaxb;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;

import org.eclipse.persistence.exceptions.ConversionException;
import org.eclipse.persistence.internal.jaxb.many.ManyValue;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.converters.Converter;
import org.eclipse.persistence.sessions.Session;

/**
 * Converts an array, a collection or a map to the generated class it is mapped with. It is
 * nested in the converter of an XmlAdapter which converts a single object to such a type.
 */
public class ManyValueConverter implements Converter {

    // the first one which has the interface is used
    private static final List<Class<?>> IMPLEMENTATIONS = List.of(ArrayList.class, HashSet.class, LinkedHashSet.class, TreeSet.class,
            LinkedList.class, HashMap.class, LinkedHashMap.class, TreeMap.class, ConcurrentHashMap.class, ConcurrentSkipListMap.class);

    private final Class<?> manyValueClass;
    private final Class<?> containerClass;

    /**
     * @param manyValueClass the generated subclass of ManyValue
     * @param containerClass the collection or map class used by the adapter, null for an array
     */
    public ManyValueConverter(Class<?> manyValueClass, Class<?> containerClass) {
        this.manyValueClass = manyValueClass;
        this.containerClass = containerClass;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object convertObjectValueToDataValue(Object objectValue, Session session) {
        if (objectValue == null) {
            return null;
        }
        ManyValue<?, Object> manyValue = (ManyValue<?, Object>) newInstance(manyValueClass);
        manyValue.setItem(objectValue);
        return manyValue;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object convertDataValueToObjectValue(Object dataValue, Session session) {
        if (dataValue == null) {
            return null;
        }
        ManyValue<?, ?> manyValue = (ManyValue<?, ?>) dataValue;
        if (manyValue.isArray()) {
            if (manyValue.getAdaptedValue() == null) {
                // the element has no items
                manyValue.setAdaptedValue(new ArrayList<>());
            }
            return manyValue.getItem();
        }
        Object item = manyValue.getItem();
        if (containerClass.isInstance(item)) {
            return item;
        }
        Object container = newInstance(getImplementation());
        if (item instanceof Map) {
            ((Map<Object, Object>) container).putAll((Map<?, ?>) item);
        } else if (item != null) {
            ((Collection<Object>) container).addAll((Collection<?>) item);
        }
        return container;
    }

    private Class<?> getImplementation() {
        if (containerClass.isInterface()) {
            for (Class<?> implementation : IMPLEMENTATIONS) {
                if (containerClass.isAssignableFrom(implementation)) {
                    return implementation;
                }
            }
        }
        return containerClass;
    }

    private Object newInstance(Class<?> type) {
        try {
            return PrivilegedAccessHelper.newInstanceFromClass(type);
        } catch (ReflectiveOperationException e) {
            throw ConversionException.couldNotBeConverted(this, type, e);
        }
    }

    @Override
    public boolean isMutable() {
        return false;
    }

    @Override
    public void initialize(DatabaseMapping mapping, Session session) {
        // nothing to initialize
    }
}
