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
package org.eclipse.persistence.jpa.test.query.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Columns that native queries pass to constructors. The syntax of a cast would depend on the database. */
@Entity
@Table(name = "CONSTRUCTOR_VALUE")
public class ConstructorValue {

    @Id
    private int id;

    @Column(name = "LARGE_VALUE")
    private long largeValue;

    @Column(name = "DECIMAL_VALUE", precision = 10, scale = 4)
    private BigDecimal decimalValue;

    @Column(name = "TIME_VALUE", secondPrecision = 6)
    private LocalDateTime timeValue;

    public ConstructorValue() {
    }

    public ConstructorValue(int id, long largeValue, BigDecimal decimalValue, LocalDateTime timeValue) {
        this.id = id;
        this.largeValue = largeValue;
        this.decimalValue = decimalValue;
        this.timeValue = timeValue;
    }
}
