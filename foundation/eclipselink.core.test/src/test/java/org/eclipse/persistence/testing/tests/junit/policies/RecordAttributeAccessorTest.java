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

package org.eclipse.persistence.testing.tests.junit.policies;

import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.internal.descriptors.RecordAttributeAccessor;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class RecordAttributeAccessorTest {

    public record Price(int amount, String currency) {
        @Override
        public String currency() {
            return currency.toUpperCase();
        }
    }

    @Test
    public void readsThroughTheAccessor() {
        RecordAttributeAccessor accessor = accessor("currency");
        assertFalse(accessor.isInitialized());
        accessor.initializeAttributes(Price.class);
        assertTrue(accessor.isInitialized());
        assertEquals("EUR", accessor.getAttributeValueFromObject(new Price(5, "eur")));
        assertEquals(String.class, accessor.getAttributeClass());
        assertEquals(String.class, accessor.getSetMethodParameterType());
    }

    @Test
    public void setFails() {
        RecordAttributeAccessor accessor = accessor("amount");
        accessor.initializeAttributes(Price.class);
        Price price = new Price(5, "eur");
        DescriptorException exception = assertThrows(DescriptorException.class, () -> accessor.setAttributeValueInObject(price, 6));
        assertEquals(DescriptorException.CANNOT_SET_RECORD_COMPONENT, exception.getErrorCode());
        assertTrue(exception.getMessage(), exception.getMessage().contains("[amount]"));
        assertTrue(exception.getMessage(), exception.getMessage().contains(Price.class.getName()));
        assertEquals(5, price.amount());
    }

    @Test
    public void unknownComponentFails() {
        RecordAttributeAccessor accessor = accessor("missing");
        assertThrows(DescriptorException.class, () -> accessor.initializeAttributes(Price.class));
    }

    private static RecordAttributeAccessor accessor(String component) {
        RecordAttributeAccessor accessor = new RecordAttributeAccessor();
        accessor.setAttributeName(component);
        accessor.setGetMethodName(component);
        return accessor;
    }
}
