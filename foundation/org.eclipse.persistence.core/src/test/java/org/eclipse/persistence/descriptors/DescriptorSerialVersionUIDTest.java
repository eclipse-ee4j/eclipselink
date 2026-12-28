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
package org.eclipse.persistence.descriptors;

import java.io.ObjectStreamClass;

import org.eclipse.persistence.internal.descriptors.FieldTransformation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Projects serialized before these classes declared a serialVersionUID can still be read. */
public class DescriptorSerialVersionUIDTest {

    @Test
    public void selectedFieldsLockingPolicy() {
        assertSerialVersionUID(767297566225596410L, SelectedFieldsLockingPolicy.class);
    }

    @Test
    public void fieldTransformation() {
        assertSerialVersionUID(2024344626807398501L, FieldTransformation.class);
    }

    private static void assertSerialVersionUID(long expected, Class<?> type) {
        assertEquals(expected, ObjectStreamClass.lookup(type).getSerialVersionUID());
    }
}
