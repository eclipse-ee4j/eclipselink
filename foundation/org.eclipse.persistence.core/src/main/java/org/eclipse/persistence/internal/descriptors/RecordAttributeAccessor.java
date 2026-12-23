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

import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.internal.helper.Helper;

/**
 * INTERNAL:
 * Reads a component of a record through its accessor method. A record has no setters, its components get
 * their values only from the constructor, so setting a value fails.
 */
public class RecordAttributeAccessor extends MethodAttributeAccessor {

    @Override
    public void initializeAttributes(Class<?> theJavaClass) throws DescriptorException {
        if (getAttributeName() == null) {
            throw DescriptorException.attributeNameNotSpecified();
        }
        try {
            setGetMethod(Helper.getDeclaredMethod(theJavaClass, getGetMethodName()));
        } catch (NoSuchMethodException | SecurityException ex) {
            DescriptorException exception = ex instanceof SecurityException
                    ? DescriptorException.securityWhileInitializingAttributesInMethodAccessor(getSetMethodName(), getGetMethodName(), theJavaClass.getName())
                    : DescriptorException.noSuchMethodWhileInitializingAttributesInMethodAccessor(getSetMethodName(), getGetMethodName(), theJavaClass.getName());
            exception.setInternalException(ex);
            throw exception;
        }
    }

    /**
     * Return the type of the component, there is no set method to ask.
     */
    @Override
    public Class<?> getSetMethodParameterType() {
        return getGetMethodReturnType();
    }

    @Override
    public boolean isInitialized() {
        return getGetMethod() != null;
    }

    /**
     * Always fails, a record can't be changed.
     */
    @Override
    public void setAttributeValueInObject(Object domainObject, Object attributeValue) throws DescriptorException {
        throw DescriptorException.cannotSetRecordComponent(getAttributeName(), domainObject == null ? null : domainObject.getClass().getName());
    }
}
