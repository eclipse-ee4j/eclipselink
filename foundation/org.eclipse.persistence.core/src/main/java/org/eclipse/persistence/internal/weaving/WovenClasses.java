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
package org.eclipse.persistence.internal.weaving;

/**
 * INTERNAL:
 * Used by code which the EclipseLink weaver adds to classes nested in managed classes.
 */
public final class WovenClasses {

    /**
     * The interfaces a class declares itself. PERF: {@link Class#getInterfaces()} returns a new array each time.
     */
    private static final ClassValue<Class<?>[]> INTERFACES = new ClassValue<>() {
        @Override
        protected Class<?>[] computeValue(Class<?> type) {
            return type.getInterfaces();
        }
    };

    private WovenClasses() {
        // no instance please
    }

    /**
     * Return if the weaver added the marker interface to this class. It is not enough if a parent has the interface:
     * the parent can be woven although the class is not, or it can be woven with other settings.
     */
    public static boolean isWoven(Class<?> type, Class<?> marker) {
        if (!marker.isAssignableFrom(type)) {
            return false;
        }
        // PERF: The compiler replaces these checks by constants, so the lookup is only needed for children of woven classes.
        Class<?> parent = type.getSuperclass();
        if (parent == null || !marker.isAssignableFrom(parent)) {
            return true;
        }
        for (Class<?> declared : INTERFACES.get(type)) {
            if (declared == marker) {
                return true;
            }
        }
        return false;
    }
}
