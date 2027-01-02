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
package org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Date;

/**
 * Removes the time from the value that it is given, and does not make a copy of the value.
 */
@Converter
public class DayConverter implements AttributeConverter<Date, Long> {
    private static final long MILLIS_OF_DAY = 24L * 60 * 60 * 1000;

    @Override
    public Long convertToDatabaseColumn(Date value) {
        if (value == null) {
            return null;
        }
        value.setTime(value.getTime() / MILLIS_OF_DAY * MILLIS_OF_DAY);
        return value.getTime();
    }

    @Override
    public Date convertToEntityAttribute(Long value) {
        return value == null ? null : new Date(value);
    }
}
