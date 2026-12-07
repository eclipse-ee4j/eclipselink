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

package org.eclipse.persistence.jpa.test.record.model;

import jakarta.persistence.Embeddable;
import jakarta.persistence.OneToMany;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Same shape as the sandbox {@code OrderHistory}: a record {@code @Embeddable}
 * holding a mappedBy {@code @OneToMany}, started with {@link Collections#emptyList()}.
 */
@Embeddable
public record RecordOrderHistory(
        @OneToMany(mappedBy = "customer")
        List<RecordCustomerOrder> orders
) {
    public static final RecordOrderHistory EMPTY = new RecordOrderHistory(Collections.emptyList());

    public RecordOrderHistory {
        if (orders == null) {
            orders = new ArrayList<>();
        }
    }
}
