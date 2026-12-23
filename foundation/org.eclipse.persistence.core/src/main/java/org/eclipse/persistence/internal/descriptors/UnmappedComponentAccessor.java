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
package org.eclipse.persistence.internal.descriptors;

import org.eclipse.persistence.mappings.AttributeAccessor;
import org.eclipse.persistence.mappings.DatabaseMapping;

import java.io.Serial;

/**
 * INTERNAL:
 * Reads the stored value of a record component that has no mapping, for example a transient one. The value is needed
 * to create a copy of the record.
 */
public class UnmappedComponentAccessor extends InstanceVariableAttributeAccessor {

    @Serial
    private static final long serialVersionUID = 1L;

    public UnmappedComponentAccessor(Class<?> recordClass, String componentName) {
        setAttributeName(componentName);
        initializeAttributes(recordClass);
    }

    /**
     * Return the attribute accessor of the mapping, so that the access type applies, or a new accessor if the component
     * has no mapping.
     *
     * @param mapping the mapping of the component, or null
     */
    public static AttributeAccessor getAccessor(Class<?> recordClass, String componentName, DatabaseMapping mapping) {
        if (mapping != null && mapping.getAttributeAccessor().isInitialized()) {
            return mapping.getAttributeAccessor();
        }
        return new UnmappedComponentAccessor(recordClass, componentName);
    }
}
