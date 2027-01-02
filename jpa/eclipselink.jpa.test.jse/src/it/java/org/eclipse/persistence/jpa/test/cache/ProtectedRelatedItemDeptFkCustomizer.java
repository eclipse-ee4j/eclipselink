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

package org.eclipse.persistence.jpa.test.cache;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedRelatedItem;

/**
 * Aliases the department foreign key so a bulk update can name that column
 * without navigating {@code i.department}.
 */
public class ProtectedRelatedItemDeptFkCustomizer implements DescriptorCustomizer {
    @Override
    public void customize(ClassDescriptor descriptor) {
        if (ProtectedRelatedItem.class.equals(descriptor.getJavaClass())) {
            descriptor.addDirectQueryKey("deptFk", "DEPARTMENT_ID");
        }
    }
}
