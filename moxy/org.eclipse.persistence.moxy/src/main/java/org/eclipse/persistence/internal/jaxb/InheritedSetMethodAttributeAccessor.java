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

import org.eclipse.persistence.internal.descriptors.MethodAttributeAccessor;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.oxm.exceptions.XMLMarshalException;

/**
 * Accesses a property whose get method overrides the one of a superclass with a more specific
 * return type, while the set method is inherited and has the type of the superclass.
 */
public class InheritedSetMethodAttributeAccessor extends MethodAttributeAccessor {

    private final String setMethodParameterTypeName;
    private final transient ClassLoader loader;

    public InheritedSetMethodAttributeAccessor(String setMethodParameterTypeName, ClassLoader loader) {
        this.setMethodParameterTypeName = setMethodParameterTypeName;
        this.loader = loader;
    }

    @Override
    protected Class<?>[] getSetMethodParameterTypes() {
        try {
            return new Class<?>[] {PrivilegedAccessHelper.getClassForName(setMethodParameterTypeName, true, loader)};
        } catch (ClassNotFoundException e) {
            throw XMLMarshalException.unmarshalException(e);
        }
    }
}
