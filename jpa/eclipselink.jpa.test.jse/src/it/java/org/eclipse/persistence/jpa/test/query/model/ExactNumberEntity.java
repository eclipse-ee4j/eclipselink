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

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.ColumnResult;
import jakarta.persistence.ConstructorResult;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SqlResultSetMapping;
import jakarta.persistence.Table;

@Entity
@Table(name = "EXACT_NUMBER")
@SqlResultSetMapping(name = "ExactNumber.columns", columns = {
        @ColumnResult(name = "LARGE_VALUE", type = Number.class),
        @ColumnResult(name = "DECIMAL_VALUE", type = Number.class)})
@SqlResultSetMapping(name = "ExactNumber.constructor", classes = @ConstructorResult(
        targetClass = ExactNumberEntity.Numbers.class, columns = {
                @ColumnResult(name = "LARGE_VALUE", type = Number.class),
                @ColumnResult(name = "DECIMAL_VALUE", type = Number.class)}))
public class ExactNumberEntity {

    @Id
    private int id;

    @Column(name = "LARGE_VALUE")
    private long largeValue;

    @Column(name = "DECIMAL_VALUE", precision = 15, scale = 2)
    private BigDecimal decimalValue;

    @Column(name = "NUMBER_VALUE", precision = 20, scale = 2)
    private Number numberValue;

    public ExactNumberEntity() {
    }

    public ExactNumberEntity(int id, long largeValue, BigDecimal decimalValue, Number numberValue) {
        this.id = id;
        this.largeValue = largeValue;
        this.decimalValue = decimalValue;
        this.numberValue = numberValue;
    }

    public Number getNumberValue() {
        return numberValue;
    }

    public record Numbers(Number large, Number decimal) {
    }
}
