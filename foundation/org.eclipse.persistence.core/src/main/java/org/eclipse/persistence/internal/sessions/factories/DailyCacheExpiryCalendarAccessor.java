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

package org.eclipse.persistence.internal.sessions.factories;

import java.time.LocalTime;
import java.util.Calendar;

import org.eclipse.persistence.descriptors.invalidation.DailyCacheInvalidationPolicy;
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.mappings.AttributeAccessor;

/**
 * Sessions XML still moves {@code expiry-time} as an {@code xsd:dateTime} calendar.
 * The stored value is the time of day.
 */
final class DailyCacheExpiryCalendarAccessor extends AttributeAccessor {
    @Override
    public Class<?> getAttributeClass() {
        return Calendar.class;
    }

    @Override
    @SuppressWarnings({"deprecation", "removal"})
    public Object getAttributeValueFromObject(Object object) {
        return ((DailyCacheInvalidationPolicy) object).getExpiryTime();
    }

    @Override
    public void setAttributeValueInObject(Object object, Object value) {
        if (value == null) {
            // The method accessor reported this null as EclipseLink-106. A raw
            // NullPointerException from calendar.get drops the mapping and descriptor.
            throw DescriptorException.targetInvocationWhileSettingValueThruMethodAccessor(
                    "setExpiryTimeOfDay", null,
                    new IllegalArgumentException("A daily cache invalidation policy requires an expiry-time value."));
        }
        Calendar calendar = (Calendar) value;
        ((DailyCacheInvalidationPolicy) object).setExpiryTimeOfDay(LocalTime.of(
                calendar.get(Calendar.HOUR_OF_DAY),
                calendar.get(Calendar.MINUTE),
                calendar.get(Calendar.SECOND),
                calendar.get(Calendar.MILLISECOND) * 1_000_000));
    }
}
