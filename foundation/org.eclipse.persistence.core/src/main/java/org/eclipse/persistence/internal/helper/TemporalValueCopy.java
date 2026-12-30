/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.internal.helper;

import java.util.Calendar;
import java.util.Date;

/**
 * INTERNAL:
 * Copies a {@link Calendar} or {@link Date} so the shared cache does not keep
 * the instance a persistence context will edit. Not an application API.
 * <p>
 * {@code clone()} keeps the runtime class, {@code Timestamp} nanos, time zone,
 * and lenient mode. The value is not locked: application code does not take
 * that lock, and locking a caller-supplied object can deadlock.
 */
public final class TemporalValueCopy {

    private TemporalValueCopy() {
    }

    /**
     * INTERNAL:
     * Return a {@code clone()} of a {@link Calendar} or {@link Date}, including
     * {@code java.sql.Date}, {@code Time}, and {@code Timestamp}. Any other value,
     * including null, is returned unchanged.
     */
    public static Object copy(Object value) {
        if (value instanceof Calendar calendar) {
            return calendar.clone();
        }
        // A type that extended both would stay on the Calendar path.
        if (value instanceof Date date) {
            return date.clone();
        }
        return value;
    }

    /**
     * INTERNAL:
     * Return whether {@code value} is a {@link Calendar} or {@link Date}.
     * Those instances must not be shared between the cache and a persistence context.
     */
    public static boolean isSharedMutableTemporal(Object value) {
        return value instanceof Calendar || value instanceof Date;
    }
}
